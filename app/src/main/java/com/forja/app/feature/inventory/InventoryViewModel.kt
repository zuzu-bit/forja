package com.forja.app.feature.inventory

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.forja.app.ForjaApp
import com.forja.app.core.cleanup.Album
import com.forja.app.core.cleanup.CleanupEngine
import com.forja.app.core.cleanup.DocumentOrganizer
import com.forja.app.core.cleanup.OrgItem
import com.forja.app.core.cleanup.OrganizerJobs
import com.forja.app.core.cleanup.OrganizerLedger
import com.forja.app.core.inventory.AllFiles
import com.forja.app.core.inventory.ApplyResult
import com.forja.app.core.inventory.ConsentLog
import com.forja.app.core.inventory.DocCounter
import com.forja.app.core.inventory.DocDest
import com.forja.app.core.inventory.InvDest
import com.forja.app.core.inventory.InvKind
import com.forja.app.core.inventory.InvPlan
import com.forja.app.core.inventory.InvProgress
import com.forja.app.core.inventory.InvScope
import com.forja.app.core.inventory.Inventory
import com.forja.app.core.inventory.MediaRoots
import com.forja.app.core.inventory.MoveDiag
import com.forja.app.core.inventory.MoveReason
import com.forja.app.core.inventory.StorageLens
import com.forja.app.core.inventory.StorageSnapshot
import com.forja.app.core.inventory.TreePaths
import com.forja.app.core.inventory.mediaRootFromTree
import com.forja.app.core.music.DiagResult
import com.forja.app.core.music.Music
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Ce a ales omul în S1. `lastN` = N-ul din „Ultimele N” (reținut în Prefs). */
data class StartSelection(
    val kind: InvKind = InvKind.Photos,
    val scope: ScopeChoice = ScopeChoice.All,
    val albumId: Long? = null,
    val albumName: String? = null,
    val lastN: Int = 500
)

/** Cum s-a încheiat o aplicare. Partial = pagina de rezultat (motivul + o acțiune), nu mai e toast + dosare. */
enum class ApplyOutcome { Complete, Partial, Cancelled }

/** Ce a dat „Alt dosar…” la poze (4.4.2). */
enum class PhotoPick {
    /** Ales: e noua destinație. */
    Set,
    /** Ales, dar în afara Pictures/DCIM și fără acces complet: confirmarea cere accesul („Aplică” îl cere întâi). */
    NeedsAccess,
    /** Sub Android 11 nu există acces complet: doar Pictures sau DCIM. */
    OnlyStandard,
    /** Rădăcina memoriei, Android/…, cardul sau alt furnizor. */
    Invalid
}

/**
 * Inventarul pe ecran: alegerile din S1 (cu cifrele reale din galerie / folder și estimarea sinceră a motorului),
 * editările din dosare și aplicarea (dialogurile sistemului în bucăți de ≤ 500, apoi Inventory.apply).
 * Analiza propriu-zisă e a motorului (core/inventory), în fundal; aici doar o pornim și o urmărim.
 */
class InventoryViewModel(app: Application) : AndroidViewModel(app) {
    private val forja = app as ForjaApp
    private val ctx: Context get() = getApplication()

    val progress: StateFlow<InvProgress?> = Inventory.progress
    val plan: StateFlow<InvPlan?> = Inventory.plan
    val contractSigned: StateFlow<Boolean> =
        forja.prefs.contractSigned.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // ─────────────────────────── S1: alegeri și cifre ───────────────────────────

    private val _selection = MutableStateFlow(StartSelection())
    val selection: StateFlow<StartSelection> = _selection.asStateFlow()

    private data class PhotoStats(val access: Boolean, val count: Int?, val bytes: Long?)
    /** `count`/`bytes` = fișierele libere, `organized` = cele deja în dosare (DocCensus). */
    private data class DocStats(val tree: Uri?, val name: String?, val count: Int?, val bytes: Long?, val organized: Int? = null)

    private val photo = MutableStateFlow(PhotoStats(access = InvPermissions.hasPhotoAccess(app), count = null, bytes = null))
    private val docs = MutableStateFlow(DocStats(null, null, null, null))
    private val estimate = MutableStateFlow<Int?>(null)
    private val laptop = MutableStateFlow<List<OrgItem>>(emptyList())
    private val storageLens = MutableStateFlow<StorageSnapshot?>(null)
    private val userPromptFlow = MutableStateFlow(DEFAULT_ORGANIZE_PROMPT)

    private val _refineNote = MutableStateFlow<String?>(null)
    val refineNote: StateFlow<String?> = _refineNote.asStateFlow()
    private val _refining = MutableStateFlow(false)
    val refining: StateFlow<Boolean> = _refining.asStateFlow()

    private val _albums = MutableStateFlow<List<Album>?>(null)
    val albums: StateFlow<List<Album>?> = _albums.asStateFlow()

    /** Starea S1, fără partea „rulare” (o adaugă ecranul din progres). */
    val start: StateFlow<StartUiState> = combine(
        combine(_selection, photo, docs) { s, p, d -> Triple(s, p, d) },
        combine(estimate, laptop, storageLens, userPromptFlow) { e, l, st, pr -> listOf(e, l, st, pr) }
    ) { (s, p, d), extras ->
        @Suppress("UNCHECKED_CAST")
        StartUiState(
            kind = s.kind,
            photoAccess = p.access,
            photoCount = p.count,
            photoBytes = p.bytes,
            scope = s.scope,
            lastN = s.lastN,
            albumName = s.albumName,
            docFolder = d.name,
            docCount = d.count,
            docBytes = d.bytes,
            docOrganized = d.organized,
            estimateSec = extras[0] as? Int,
            laptopPending = (extras[1] as? List<*>)?.size ?: 0,
            storage = extras[2] as? StorageSnapshot,
            userPrompt = extras[3] as? String ?: DEFAULT_ORGANIZE_PROMPT
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StartUiState())

    private val organizer = DocumentOrganizer(app, forja.prefs)

    // Numărătoarea folderului: ultima terminată și cea în curs. Declarate ÎNAINTEA lui init, care pornește prima
    // numărătoare (un inițializator scris mai jos ar suprascrie docsJob după init).
    private var docsAt = 0L
    private var docsJob: Job? = null

    // „Acces la toate fișierele” (4.4.2). Tot înaintea lui init: colectorul de mai jos le citește pe loc (Main.immediate).
    private val _allFiles = MutableStateFlow(AllFiles.granted())
    /** Accesul complet e dat (se recitește la fiecare revenire în ecran și la întoarcerea din setări). */
    val allFiles: StateFlow<Boolean> = _allFiles.asStateFlow()
    private val _access = MutableStateFlow<AccessUi?>(null)
    /** Rândul „Acces complet” din confirmare; null = nu e nevoie (dat, documente, sub Android 11, nimic de mutat). */
    val access: StateFlow<AccessUi?> = _access.asStateFlow()

    init {
        // Motorul face și muncă de CPU (plan, grupare) pe firul apelantului: nimic din el pe firul principal.
        viewModelScope.launch(Dispatchers.Default) { try { Inventory.load(ctx) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        refreshPhotoStats()
        // Prima numărătoare trece prin docsJob: revenirea în ecran (ON_RESUME imediat după compunere) nu mai pornește
        // un al doilea BFS în paralel cu ea.
        docsJob = viewModelScope.launch { loadDocTree(organizer.persistedTree()) }
        // „Ultimele N”: ultima alegere.
        viewModelScope.launch {
            val n = try { forja.prefs.inventoryLastN.first() } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
            if (n > 0) _selection.value = _selection.value.copy(lastN = n)
        }
        // Estimarea sinceră a motorului, la fiecare schimbare de alegere (cu o mică întârziere, ca să nu alerge la fiecare
        // atingere) și când se schimbă ce e de făcut (fișiere libere după o aplicare, poze aruncate).
        viewModelScope.launch {
            combine(_selection, photo, docs) { s, p, d -> EstimateKey(s, p.access, p.count, d.tree, d.count) }
                .distinctUntilChanged()
                .collectLatest { (s, access, _, tree) ->
                    delay(220)
                    val scope = scopeOf(s, tree)
                    val sec = when {
                        s.kind == InvKind.Photos && !access -> null
                        s.kind == InvKind.Documents && tree == null -> null
                        else -> try {
                            withContext(Dispatchers.Default) { Inventory.estimateSec(ctx, s.kind, scope) }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    }
                    estimate.value = sec?.takeIf { it > 0 }
                }
        }
        // Mutările aprobate din laptop (organizarea de pe site) care așteaptă acordul Android.
        viewModelScope.launch { OrganizerLedger.changed.collect { refreshLaptop() } }
        // Rândul „Acces complet”: din plan (mutările rămase, a cui sunt, dosarul ales) și din starea accesului.
        viewModelScope.launch {
            combine(plan, _allFiles) { p, g -> p to g }.collectLatest { (p, g) ->
                _access.value = try { accessOf(p, g) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            }
        }
    }

    private data class EstimateKey(val s: StartSelection, val access: Boolean, val photos: Int?, val tree: Uri?, val docs: Int?)

    fun pickKind(kind: InvKind) {
        _selection.value = _selection.value.copy(kind = kind)
        // Pe „Documente” cifrele din placă trebuie să fie proaspete (cel mult o dată la 30 s, ca la revenire).
        if (kind == InvKind.Documents) refreshDocs(force = false)
    }

    /**
     * „Ultimele N” din foaie: N ≥ câte poze are galeria înseamnă de fapt „Tot” (și nu se reține); altfel scopul trece
     * pe „Ultimele N” și N se ține minte pentru data viitoare.
     */
    fun pickLastN(n: Int) {
        if (n <= 0) return
        val total = photo.value.count
        if (total != null && total > 0 && n >= total) {
            _selection.value = _selection.value.copy(scope = ScopeChoice.All)
            return
        }
        val v = n.coerceIn(1, 999_999)
        _selection.value = _selection.value.copy(scope = ScopeChoice.LastN, lastN = v)
        viewModelScope.launch { try { forja.prefs.setInventoryLastN(v) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    fun pickScope(scope: ScopeChoice) {
        val s = _selection.value
        _selection.value = if (scope == ScopeChoice.Album && s.albumId == null) s else s.copy(scope = scope)
    }

    fun pickAlbum(album: Album) {
        _selection.value = _selection.value.copy(scope = ScopeChoice.Album, albumId = album.bucketId, albumName = album.name)
    }

    fun loadAlbums() {
        if (_albums.value != null) return
        viewModelScope.launch {
            _albums.value = try {
                CleanupEngine(ctx, forja.prefs).albums(includeVideos = true)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        }
    }

    /** Recitește accesul la galerie și cifrele (după dialogul de permisiune sau la revenirea în ecran). */
    fun refreshPhotoStats() {
        viewModelScope.launch {
            val access = InvPermissions.hasPhotoAccess(ctx)
            photo.value = photo.value.copy(access = access)
            if (!access) return@launch
            val (count, bytes) = withContext(Dispatchers.IO) { galleryStats(ctx) }
            photo.value = PhotoStats(true, count, bytes)
            val snap = try { StorageLens.snapshot(ctx, docs.value.count ?: 0, docs.value.bytes ?: 0L) } catch (_: Exception) { null }
            if (snap != null) storageLens.value = snap
        }
    }

    /** Folderul ales din selectorul sistemului; `startAfter` = „Începe” a cerut folderul, deci pornim imediat. */
    fun onTreePicked(tree: Uri, startAfter: Boolean = false, onStarted: () -> Unit = {}) {
        viewModelScope.launch {
            organizer.rememberTree(tree)
            docs.value = DocStats(tree, organizer.treeName(tree), null, null)
            if (startAfter && _selection.value.kind == InvKind.Documents && start()) onStarted()
            docsJob?.cancel()
            docsJob = viewModelScope.launch { loadDocTree(tree) }
        }
    }

    /**
     * Numărătoarea folderului (fișiere libere + în dosare). La același folder cifrele vechi rămân pe placă până vin
     * cele noi (fără „—” la fiecare revenire în ecran).
     */
    private suspend fun loadDocTree(tree: Uri?) {
        if (tree == null) return
        val name = organizer.treeName(tree)
        if (docs.value.tree != tree) docs.value = DocStats(tree, name, null, null)
        val c = try { DocCounter.census(ctx, tree) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        docsAt = SystemClock.elapsedRealtime()
        if (docs.value.tree == tree) docs.value = DocStats(tree, name, c?.loose, c?.looseBytes, c?.organized)
    }

    /** Recitește folderul: după o aplicare ([force]) sau la revenirea în ecran (cel mult o dată la 30 s — BFS-ul costă). */
    fun refreshDocs(force: Boolean) {
        val tree = docs.value.tree ?: return
        if (!force && (docsJob?.isActive == true || SystemClock.elapsedRealtime() - docsAt < DOCS_REFRESH_MS)) return
        docsJob?.cancel()
        docsJob = viewModelScope.launch { loadDocTree(tree) }
    }

    /**
     * Ecranul revine în față: galeria și folderul se pot fi schimbat între timp. Folderul (BFS întreg) doar pe
     * „Documente”; pe „Poze” îl recitim când omul trece pe „Documente” ([pickKind]).
     */
    fun onResume() {
        refreshPhotoStats()
        refreshAllFiles()
        if (_selection.value.kind == InvKind.Documents) refreshDocs(force = false)
    }

    val hasDocTree: Boolean get() = docs.value.tree != null

    // ─────────────────────────── Destinația („Locație”) ───────────────────────────

    /** Rândul ales în „Locație”. Se reține pentru rularea următoare. */
    fun setDestination(dest: InvDest) {
        when (dest) {
            is InvDest.Media -> setPhotoRoot(dest.root)
            is InvDest.Tree -> setDocsDest(dest.tree)
        }
    }

    private fun setPhotoRoot(root: String) {
        val r = MediaRoots.normalize(root, anyTop = true) ?: return
        edit { Inventory.setDestination(InvDest.Media(r)) }
        viewModelScope.launch { try { forja.prefs.setInventoryPhotoRoot(r) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    /**
     * „Alt dosar…” (poze): folderul ales în selector, tradus în RELATIVE_PATH. De la 4.4.2 orice dosar din memoria
     * internă: se reține pe loc (e alegerea omului), iar unul din afara Pictures/DCIM, fără acces complet, face ca
     * rândul „Acces complet” din confirmare să-l ceară ([PhotoPick.NeedsAccess]) — nu mai e refuzat cu un toast.
     */
    fun pickPhotoFolder(tree: Uri): PhotoPick {
        val root = mediaRootFromTree(tree) ?: return PhotoPick.Invalid
        val standard = MediaRoots.standard(root)
        if (!standard && !AllFiles.available) return PhotoPick.OnlyStandard
        setPhotoRoot(root)
        return if (!standard && !refreshAllFiles()) PhotoPick.NeedsAccess else PhotoPick.Set
    }

    // ─────────────────────────── „Acces la toate fișierele” (4.4.2) ───────────────────────────

    /** Recitește accesul complet; întoarce starea nouă. */
    fun refreshAllFiles(): Boolean {
        val g = AllFiles.granted()
        _allFiles.value = g
        return g
    }

    /** Rândul din confirmare pentru planul [p]: null când nu e nevoie de el. */
    private suspend fun accessOf(p: InvPlan?, granted: Boolean): AccessUi? {
        if (p == null || p.kind != InvKind.Photos || !AllFiles.available || granted) return null
        val owners = withContext(Dispatchers.Default) { Inventory.pendingOwners(ctx) }
        if (owners.pending == 0) return null
        val root = (p.dest as? InvDest.Media)?.root ?: MediaRoots.DEFAULT
        val app = owners.owners.keys.singleOrNull()?.let { appLabel(it) }
        return AccessUi(owned = owners.owned, app = app, apps = owners.owners.size, forDest = !MediaRoots.standard(root))
    }

    /** Numele aplicației („WhatsApp”) din pachet, doar pentru ecran (niciodată în jurnal); null dacă nu se vede. */
    private fun appLabel(pkg: String): String? = try {
        val pm = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(info).toString().trim().takeIf { it.isNotEmpty() && it.length <= 40 }
    } catch (_: Exception) {
        null
    }

    private var accessAt = 0L
    /** Sub atât, un „anulat” fără acces vine de la o trambulină a setărilor, nu de la om (nimeni nu comută așa de repede). */
    private val EARLY_MS = 1_500L

    /**
     * S-a cerut accesul ([from]: `confirm` = „Permite” din confirmare, `dest` = „Aplică” cu un dosar care îl cere,
     * `result` = „Permite accesul” de pe pagina de rezultat); [opened] = pagina de setări s-a deschis.
     */
    fun onAccessAsked(from: String, opened: Boolean) {
        accessAt = now()
        ConsentLog.add(ctx, "A_ASK", if (opened) DiagResult.OK else DiagResult.ERROR, 0, from)
    }

    /**
     * Întoarcerea din setări: starea nouă a accesului (și rândul ei în jurnal). Null = încă nu se știe: fără acces, dar
     * „anulat” a venit pe loc ([EARLY_MS]) — setările s-au deschis în altă fereastră (Settings pe două panouri, unele
     * versiuni OEM) și omul abia acum ajunge la comutator. Atunci cererea rămâne deschisă, iar [onAccessResume] o
     * încheie la revenirea în ecran.
     */
    fun onAccessReturned(): Boolean? = settleAccess()

    /**
     * ON_RESUME: încheie o cerere rămasă deschisă (vezi [onAccessReturned]). Null = nicio cerere deschisă sau prea
     * devreme; altfel starea accesului (rândul A_RESULT se scrie acum).
     */
    fun onAccessResume(): Boolean? = if (accessAt == 0L) null else settleAccess()

    private fun settleAccess(): Boolean? {
        val g = refreshAllFiles()
        val waited = if (accessAt > 0L) now() - accessAt else 0L
        if (!g && accessAt > 0L && waited < EARLY_MS) return null
        ConsentLog.add(ctx, "A_RESULT", if (g) DiagResult.OK else DiagResult.REFUSED, waited)
        accessAt = 0L
        ConsentLog.flush(ctx)
        return g
    }

    /**
     * Documente: alt folder (`tree`, dosarele direct în el) sau `null` = „Organizate” în folderul ales. Permisiunea
     * noii destinații se păstrează (planul se poate aplica după zile); a celei vechi se eliberează, dacă nu e și sursa.
     */
    fun setDocsDest(tree: Uri?) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val source = plan.value?.source ?: docs.value.tree
                val chosen = tree?.takeUnless { source != null && TreePaths.same(it, source) }
                val old = DocDest.savedTree(ctx, forja.prefs)
                if (chosen != null) DocDest.take(ctx, chosen)
                forja.prefs.setInventoryDocsDest(chosen?.toString() ?: "")
                val savedSource = try { forja.prefs.cleanupDocsTree.first() } catch (_: Exception) { "" }
                if (old != null && (chosen == null || !TreePaths.same(old, chosen)) && (source == null || !TreePaths.same(old, source)) &&
                    old.toString() != savedSource) DocDest.release(ctx, old)
                Inventory.setDestination(InvDest.Tree(chosen, if (chosen == null) DocumentOrganizer.ROOT_FOLDER else ""))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** Unde pornește selectorul „Alt folder…”: destinația curentă, altfel folderul analizat. */
    fun docsPickerStart(): Uri? {
        val p = plan.value
        val tree = (p?.dest as? InvDest.Tree)?.tree ?: p?.source ?: docs.value.tree ?: return null
        val id = TreePaths.treeDocId(tree) ?: return null
        return try { android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id) } catch (_: Exception) { null }
    }

    /** Pornește analiza în fundal. False dacă lipsește folderul (documente). */
    fun start(): Boolean {
        val s = _selection.value
        val tree = docs.value.tree
        if (s.kind == InvKind.Documents && tree == null) return false
        _refineNote.value = null
        Inventory.start(ctx, s.kind, scopeOf(s, tree), userPromptFlow.value)
        return true
    }

    fun setUserPrompt(prompt: String) {
        userPromptFlow.value = prompt.take(320)
    }

    fun refinePlan(instruction: String, onMessage: (String) -> Unit = {}) {
        val clean = instruction.trim()
        if (clean.isEmpty() || _refining.value) return
        _refining.value = true
        viewModelScope.launch {
            try {
                val res = Inventory.refine(ctx, clean)
                res.onSuccess { msg ->
                    _refineNote.value = msg
                    onMessage(msg)
                }.onFailure { err ->
                    onMessage(err.message ?: "Nu am putut ajusta planul acum.")
                }
            } finally {
                _refining.value = false
            }
        }
    }

    fun undoAppliedRun(onResult: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val count = Inventory.undoLastRun(ctx)
            _done.value = _done.value?.copy(canUndo = false, undoneCount = count)
            refreshPhotoStats()
            onResult(count)
        }
    }

    fun cancelRun() = Inventory.cancel(ctx)

    fun discardPlan() {
        viewModelScope.launch(Dispatchers.Default) { try { Inventory.clear(ctx) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    private fun scopeOf(s: StartSelection, tree: Uri?): InvScope = when {
        s.kind == InvKind.Documents -> InvScope(all = true, tree = tree)
        s.scope == ScopeChoice.LastN -> InvScope(all = false, lastN = s.lastN)
        s.scope == ScopeChoice.Album && s.albumId != null -> InvScope(all = false, bucketId = s.albumId)
        else -> InvScope(all = true)
    }

    // ─────────────────────────── Editări în plan ───────────────────────────

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.Default) { try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    fun rename(folderId: String, name: String) {
        val n = name.trim()
        if (n.isNotEmpty()) edit { Inventory.rename(folderId, n) }
    }

    fun move(ids: Collection<String>, toFolderId: String) = edit { Inventory.move(ids.toList(), toFolderId) }
    fun toTrash(ids: Collection<String>) = edit { Inventory.toTrash(ids.toList()) }
    fun keep(ids: Collection<String>) = edit { Inventory.keep(ids.toList()) }
    fun merge(fromId: String, intoId: String) = edit { Inventory.merge(fromId, intoId) }
    fun dissolve(folderId: String) = edit { Inventory.dissolve(folderId) }

    fun newFolder(name: String, ids: Collection<String>) {
        val n = name.trim().ifEmpty { "Dosar nou" }
        edit { Inventory.newFolder(n, ids.toList()) }
    }

    // ─────────────────────────── Dialogurile sistemului ───────────────────────────

    private val gate = ConsentGate<IntentSender>()
    /**
     * Dialogul de sistem cerut acum (scriere / coș / laptop). Rămâne publicat până la răspuns sau renunțare — nu dispare
     * la lansare —, deci ecranul îl poate cere din nou, iar „Înapoi la dosare” îl poate închide oricând (ConsentGate).
     */
    val consent: StateFlow<ConsentGate.Request<IntentSender>?> = gate.current

    /** Pozele din laptop din cererea în curs (o cerere refăcută le cere din nou). */
    private var laptopAsk: List<Uri> = emptyList()

    // Pentru jurnal (ConsentLog): când s-a cerut acordul curent și când s-a lansat ultima lui încercare.
    private var askAt = 0L
    private var launchAt = 0L
    private fun now() = SystemClock.uptimeMillis()

    private suspend fun ask(sender: IntentSender, kind: ConsentGate.Kind): ConsentGate.Answer {
        askAt = now()
        launchAt = 0L
        ConsentLog.add(ctx, "${kind.code}_ASK", DiagResult.OK, 0, null, sender.creatorPackage)
        return gate.ask(sender, kind)
    }

    /** Ecranul a lansat încercarea [attempt] a cererii [id] (launcher.launch() a trecut). */
    fun onConsentLaunched(id: Long, attempt: Int) {
        if (gate.launched(id, attempt)) launchAt = now()
    }

    /**
     * Rezultatul dialogului (ActivityResult). Cererea se scoate înainte de completare, deci bucla poate cere pe loc
     * dialogul următor. [sendFailed]: PendingIntent-ul n-a putut fi trimis (anulat / folosit) — nu e „Nu”-ul omului,
     * ci un dialog care n-a apărut.
     */
    fun onDialogResult(ok: Boolean, sendFailed: Boolean = false) {
        val r = gate.current.value
        val k = r?.kind?.code ?: "X"
        val ms = if (launchAt > 0L) now() - launchAt else 0L
        val tag = r?.tag ?: "-"
        if (sendFailed) {
            ConsentLog.add(ctx, "${k}_RESULT", DiagResult.ERROR, ms, "$tag send")
            gate.dropLaunch()?.let { onConsentMissing(it.id, it.attempt, "send") }
            return
        }
        // Rândul se scrie ÎNAINTE de răspuns: răspunsul poate relua bucla pe loc, care notează deja cererea următoare.
        val o = gate.peek()
        val res = if (o != ConsentGate.Outcome.APPLIED) DiagResult.SKIPPED else if (ok) DiagResult.OK else DiagResult.REFUSED
        ConsentLog.add(ctx, "${k}_RESULT", res, ms, if (o == ConsentGate.Outcome.APPLIED) tag else "$tag ${o.name.lowercase()}")
        gate.answer(ok)
    }

    /**
     * Încercarea [attempt] a cererii [id] nu a acoperit ecranul, nu s-a putut trimite sau a revenit fără răspuns
     * ([why]: timeout / launch / send / resume). Prima dată o refacem singuri; apoi pagina arată cele două acțiuni.
     */
    fun onConsentMissing(id: Long, attempt: Int, why: String) {
        val r = gate.current.value ?: return
        when (gate.missing(id, attempt)) {
            ConsentGate.Missing.RENEW -> renewConsent("auto:$why")
            ConsentGate.Missing.STUCK -> ConsentLog.add(ctx, "${r.kind.code}_STUCK", DiagResult.TIMEOUT, now() - askAt, "${r.tag} $why")
            ConsentGate.Missing.IGNORED -> Unit
        }
    }

    /**
     * „Încearcă din nou”: aceeași bucată, cu o cerere MediaStore nouă (PendingIntent-urile ei sunt ONE_SHOT). Doar din
     * starea blocată: a doua atingere, venită înaintea recompunerii, nu mai cere încă o cerere.
     */
    fun retryConsent() {
        if (gate.current.value?.stuck == true) renewConsent("user")
    }

    /** Încercările în curs de refacere (`r<id>a<încercare>`): o revenire sau o atingere dublă nu cere încă o cerere. */
    private val renewing = HashSet<String>()

    /**
     * Aceeași bucată, cu o cerere nouă. Coșul întreabă întâi MediaStore ce e deja la coș, pe IO: cererea rămâne așa cum
     * e până atunci, iar poarta aplică refacerea doar dacă e tot aceeași cerere, la aceeași încercare
     * ([ConsentGate.renewed]). Scrierea și laptopul se refac pe loc, ca înainte.
     */
    private fun renewConsent(why: String) {
        val r = gate.current.value ?: return
        if (!renewing.add(r.tag)) return
        viewModelScope.launch {
            try {
                val rebuilt: ConsentGate.Renewal<IntentSender> = try {
                    when (r.kind) {
                        ConsentGate.Kind.WRITE -> Inventory.writeRequest(ctx, activeLoop?.skip.orEmpty())?.let { ConsentGate.Renewal.Again(it) } ?: ConsentGate.Renewal.Drop
                        // Toată bucata deja la coș = acordul a fost dat, dar rezultatul lui s-a pierdut: DA, iar bucla o numără.
                        ConsentGate.Kind.TRASH -> Inventory.trashRequest(ctx).renewal()
                        ConsentGate.Kind.LAPTOP -> CleanupEngine(ctx, forja.prefs).writeRequest(laptopAsk)?.let { ConsentGate.Renewal.Again(it) }
                            ?: ConsentGate.Renewal.Drop
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ConsentGate.Renewal.Drop
                }
                // Cât s-a refăcut, cererea ar fi putut-o închide un rezultat întârziat sau „Înapoi la dosare”: atunci nu se aplică.
                val cur = gate.current.value
                val same = cur != null && cur.id == r.id && cur.attempt == r.attempt
                val note = "${r.tag} $why" + (if (rebuilt == ConsentGate.Renewal.Done) " trashed" else "") + (if (same) "" else " stale")
                val res = if (!same) DiagResult.SKIPPED else if (rebuilt == ConsentGate.Renewal.Drop) DiagResult.ERROR else DiagResult.OK
                // Rândul ÎNAINTE de refacere: DA / RENUNȚAT reiau bucla pe loc, care notează deja pasul următor.
                ConsentLog.add(ctx, "${r.kind.code}_RETRY", res, now() - askAt, note, (rebuilt as? ConsentGate.Renewal.Again)?.payload?.creatorPackage)
                // Imposibil de refăcut: FORJA renunță (nu omul) — aplicarea se oprește cu „Nu s-a aplicat tot.”, planul rămâne.
                gate.renewed(r.id, r.attempt, rebuilt)
            } finally {
                renewing.remove(r.tag)
            }
        }
    }

    /**
     * „Înapoi la dosare” (buton sau gest), cât cererea e blocată: la fel ca „Nu” în dialog — planul rămâne întreg,
     * ecranul revine la dosare. Fără cerere publicată (n-ar trebui să se întâmple) oprim aplicarea direct.
     */
    fun cancelConsent(source: String) {
        val r = gate.current.value
        if (r != null) {
            ConsentLog.add(ctx, "${r.kind.code}_BACK", DiagResult.REFUSED, now() - askAt, "${r.tag} $source")
            gate.cancel(ConsentGate.Answer.NO)
            return
        }
        if (_applyWaiting.value) {
            ConsentLog.add(ctx, "APPLY_END", DiagResult.REFUSED, 0, "back:norequest")
            _outcome.value = ApplyOutcome.Cancelled
            applyJob?.cancel()
        }
    }

    // ─────────────────────────── Aplicarea (S6) ───────────────────────────

    private val _applyWaiting = MutableStateFlow(false)
    /** Așteptăm răspunsul la un dialog de sistem. */
    val applyWaiting: StateFlow<Boolean> = _applyWaiting.asStateFlow()

    private val _applyProgress = MutableStateFlow(0 to 0)
    val applyProgress: StateFlow<Pair<Int, Int>> = _applyProgress.asStateFlow()

    private val _outcome = MutableStateFlow<ApplyOutcome?>(null)
    val outcome: StateFlow<ApplyOutcome?> = _outcome.asStateFlow()
    fun consumeOutcome() { _outcome.value = null }

    private val _done = MutableStateFlow<DoneUiState?>(null)
    val done: StateFlow<DoneUiState?> = _done.asStateFlow()

    private var applyJob: Job? = null
    private val _applying = MutableStateFlow(false)
    /** Aplicarea rulează (dialoguri + mutări). */
    val applyingFlow: StateFlow<Boolean> = _applying.asStateFlow()
    val applying: Boolean get() = applyJob?.isActive == true

    /** Bucla aplicării în curs (cererile refăcute ale scrierii folosesc aceleași elemente sărite). */
    private var activeLoop: ApplyRounds? = null

    /**
     * Bucla din motor ([ApplyRounds]): dialogul de scriere (dacă e), coșul (dialog, sau nimic când bucata e deja toată
     * la coș), apoi apply(); din nou, cât runda a avut ce aplica. Un „Nu” al omului oprește tot (nimic pierdut) și
     * ecranul revine la dosare. Cu „Acces la toate fișierele” (4.4.2): nicio fereastră, o singură rundă cu tot planul.
     * La final: „Gata” când planul s-a golit, altfel pagina de rezultat (câte au rămas, motivul, o acțiune).
     */
    fun apply() {
        if (applying) return
        val p = plan.value ?: return
        val confirm = p.confirmUi()
        val mgr = p.kind == InvKind.Photos && refreshAllFiles()
        _done.value = null
        _applyProgress.value = 0 to (confirm.moves + confirm.trashCount)
        _applying.value = true
        val startedAt = now()
        ConsentLog.add(ctx, "APPLY_START", DiagResult.OK, 0, "moves=${confirm.moves} trash=${confirm.trashCount} mgr=${if (mgr) 1 else 0}")
        val loop = ApplyRounds(
            writeRequest = { skip -> Inventory.writeRequest(ctx, skip) },
            trashRequest = { Inventory.trashRequest(ctx) },
            ask = ::ask,
            waiting = { _applyWaiting.value = it },
            runApply = { manager -> runApply(manager) },
            manager = mgr
        )
        activeLoop = loop
        applyJob = viewModelScope.launch {
            var ended = "cancelled"
            var report: ApplyReport? = null
            try {
                val stop = loop.run()
                if (stop == ConsentGate.Answer.NO) { ended = "no"; _outcome.value = ApplyOutcome.Cancelled; return@launch }
                // Până la capăt, sau o cerere la care FORJA a renunțat (DROPPED): pagina spune ce s-a aplicat și ce nu.
                val r = finish(p, confirm, loop)
                report = r
                ended = when {
                    stop == ConsentGate.Answer.DROPPED -> "dropped"
                    r.fix == null -> "complete"
                    else -> "partial"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // O eroare neprevăzută (disc, MediaStore) nu lasă ecranul agățat și nu închide aplicația: ce s-a aplicat
                // a ieșit deja din plan, restul se poate reîncerca de pe pagina de rezultat.
                ended = e.javaClass.simpleName
                report = try { finish(p, confirm, loop) } catch (e2: CancellationException) { throw e2 } catch (_: Exception) {
                    _outcome.value = ApplyOutcome.Cancelled
                    null
                }
            } finally {
                _applyWaiting.value = false
                _applying.value = false
                if (activeLoop === loop) activeLoop = null
                if (loop.rounds > 0) logMoves(loop, report, mgr)
                val res = when (ended) { "complete" -> DiagResult.OK; "no", "cancelled" -> DiagResult.REFUSED; else -> DiagResult.ERROR }
                ConsentLog.add(ctx, "APPLY_END", res, now() - startedAt, "$ended rounds=${loop.rounds}")
                ConsentLog.flush(ctx)
                // Cifrele din S1 după mutări: pozele aruncate au plecat din galerie, documentele stau acum în dosare.
                refreshPhotoStats()
                if (confirm.kind == InvKind.Documents) refreshDocs(force = true)
            }
        }
    }

    /**
     * [apply], dar și când planul abia se încarcă: întoarcerea din setări după o recreare a activității (planul se
     * citește de pe disc câteva zeci de ms). Fără plan în 5 s, nimic.
     */
    fun applySoon() {
        if (plan.value != null) { apply(); return }
        viewModelScope.launch {
            val ready = withTimeoutOrNull(5_000) { plan.first { it != null } }
            if (ready != null) apply()
        }
    }

    /**
     * Pagina de după aplicare, publicată ÎNAINTE ca „applying” să cadă (ecranul trece direct la sigilare / rezultat):
     * „Gata” când planul s-a golit; altfel rezultatul — totalurile, nemutatele, UN motiv și UNA acțiune.
     */
    private suspend fun finish(p: InvPlan, confirm: ApplyConfirmUi, loop: ApplyRounds): ApplyReport {
        val total = loop.total
        val left = plan.value
        val remaining = left?.items?.keys ?: emptySet()
        val photos = p.kind == InvKind.Photos
        val report = ApplyReports.of(photos, remaining, loop.lost, loop.failures, AllFiles.available, refreshAllFiles())
        val owners = if (report.reason == MoveReason.Owned) withContext(Dispatchers.Default) { Inventory.pendingOwners(ctx).owners } else emptyMap()
        val stopped = try { Music.stopWhenDoneFlow(ctx).first() } catch (e: CancellationException) { throw e } catch (_: Exception) { true }
        val auditCards = p.foldersUi(contractSigned.value).folders.take(6)
        val hasUndo = if (photos) Inventory.hasUndoLog(ctx) else false
        _done.value = DoneUiState(
            kind = confirm.kind,
            folders = if (report.fix == null) confirm.folders else loop.landing?.segments?.size ?: 0,
            items = total.moved + total.trashed,
            freedBytes = if (total.freedBytes > 0) total.freedBytes else if (total.trashed > 0 && report.fix == null) confirm.trashBytes else 0L,
            failed = report.failed,
            musicStopped = stopped,
            place = loop.landing,
            runId = p.runId,
            showSite = contractSigned.value,
            trashed = total.trashed,
            reason = report.reason,
            ownerApp = owners.keys.singleOrNull()?.let { appLabel(it) },
            ownerApps = owners.size.coerceAtLeast(1),
            fix = report.fix,
            auditFolders = auditCards,
            canUndo = hasUndo
        )
        _outcome.value = if (report.fix == null) ApplyOutcome.Complete else ApplyOutcome.Partial
        return report
    }

    /**
     * Jurnalul mutărilor (ConsentLog): cel mult 12 rânduri M_FAIL și un M_SUM cu eșecurile pe motiv. Doar coduri și
     * dosare standard (MoveDiag): niciun nume de fișier, titlu, dosar ales sau cale.
     */
    private fun logMoves(loop: ApplyRounds, report: ApplyReport?, mgr: Boolean) {
        val fails = (report?.effective ?: loop.failures).values
        for (note in MoveDiag.failNotes(fails, mgr)) ConsentLog.add(ctx, "M_FAIL", DiagResult.ERROR, 0, note)
        ConsentLog.add(
            ctx, "M_SUM", if (fails.isEmpty()) DiagResult.OK else DiagResult.ERROR, 0,
            MoveDiag.sumNote(loop.total.moved, loop.total.trashed, MoveDiag.counts(fails), mgr)
        )
    }

    /** Inventory.apply rulează în scopul aplicației: dacă ecranul dispare, aplicarea bucății curente se termină oricum. */
    private suspend fun runApply(manager: Boolean): ApplyResult {
        val job = forja.appScope.async(Dispatchers.Default) {
            Inventory.apply(ctx, manager) { d, t -> _applyProgress.value = d to t }
        }
        return job.await()
    }

    // ─────────────────────────── Mutările aprobate din laptop ───────────────────────────

    fun setScreenVisible(on: Boolean) { OrganizerJobs.screenVisible = on }

    private fun refreshLaptop() {
        viewModelScope.launch(Dispatchers.IO) {
            laptop.value = try {
                if (forja.auth.currentUid != null) OrganizerJobs.pendingTouch(forja) else emptyList()
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        }
    }

    /** „Permite”: acordul Android pentru pozele aprobate din laptop, apoi mutările urmărite. */
    fun allowLaptop() {
        // O cerere încă publicată: „Permite” o cere din nou doar dacă e blocată (dialogul n-a apărut). Înainte, a doua
        // atingere închidea prima cerere cu „nu” și refuza mutările din laptop.
        val pending = gate.current.value
        if (pending != null) {
            if (pending.kind == ConsentGate.Kind.LAPTOP && pending.stuck) retryConsent()
            return
        }
        val items = laptop.value.take(CleanupEngine.REQUEST_CHUNK)
        if (items.isEmpty() || applying) return
        viewModelScope.launch {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    laptopAsk = items.map { Uri.parse(it.uri) }
                    val s = CleanupEngine(ctx, forja.prefs).writeRequest(laptopAsk) ?: return@launch
                    when (ask(s, ConsentGate.Kind.LAPTOP)) {
                        ConsentGate.Answer.YES -> Unit
                        ConsentGate.Answer.NO -> {
                            OrganizerJobs.declinePermission(forja, items)
                            return@launch
                        }
                        // FORJA a renunțat (Aplică a cerut alt dialog, cerere imposibil de refăcut): rămân în așteptare.
                        ConsentGate.Answer.DROPPED -> return@launch
                    }
                }
                OrganizerJobs.applyAfterPermission(forja, items)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                ConsentLog.flush(ctx)
                refreshLaptop()
            }
        }
    }

    override fun onCleared() {
        gate.cancel(ConsentGate.Answer.DROPPED)
        super.onCleared()
    }
}

/** Cel mult o numărătoare a folderului de documente la 30 s, la revenirea în ecran. */
private const val DOCS_REFRESH_MS = 30_000L

/** Permisiunile de galerie (aceleași reguli ca în Echipare) + locația din poze (API 29+) + notificările (33+). */
internal object InvPermissions {
    fun hasPhotoAccess(ctx: Context): Boolean {
        fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= 34 -> granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> granted(Manifest.permission.READ_MEDIA_IMAGES)
            else -> granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun granted(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** Ce cerem la „Începe” (poze): galeria dacă lipsește, locația din poze (29+), notificările (33+) — doar ce lipsește. */
    fun forPhotoStart(ctx: Context): Array<String> {
        val out = ArrayList<String>()
        if (!hasPhotoAccess(ctx)) {
            when {
                Build.VERSION.SDK_INT >= 34 -> out += listOf(
                    Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                )
                Build.VERSION.SDK_INT >= 33 -> out += listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                else -> out += Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }
        if (Build.VERSION.SDK_INT >= 29 && !granted(ctx, Manifest.permission.ACCESS_MEDIA_LOCATION)) out += Manifest.permission.ACCESS_MEDIA_LOCATION
        out += forNotifications(ctx)
        return out.toTypedArray()
    }

    /** Doar accesul la galerie (atingerea plăcii POZE fără acces). */
    fun forGallery(ctx: Context): Array<String> = forPhotoStart(ctx).filter { it != Manifest.permission.POST_NOTIFICATIONS }.toTypedArray()

    fun forNotifications(ctx: Context): List<String> =
        if (Build.VERSION.SDK_INT >= 33 && !granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
}

/** Câte poze și videoclipuri are galeria și cât ocupă (o trecere, doar coloana SIZE). */
private fun galleryStats(ctx: Context): Pair<Int, Long> {
    var count = 0
    var bytes = 0L
    val selection = if (Build.VERSION.SDK_INT >= 30) "${MediaStore.MediaColumns.IS_PENDING} = 0" else null
    val collections = listOf(
        if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    )
    for (c in collections) {
        try {
            ctx.contentResolver.query(c, arrayOf(MediaStore.MediaColumns.SIZE), selection, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    count++
                    if (!cur.isNull(0)) bytes += cur.getLong(0)
                }
            }
        } catch (_: Exception) {
        }
    }
    return count to bytes
}
