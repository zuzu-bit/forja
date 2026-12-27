/* FORJA 5.9 landing — interactions, bilingual i18n, Casca wardrobe, and Google Play VIP Trial signup */
(function () {
  'use strict';
  var doc = document, root = doc.documentElement;
  root.classList.add('js');
  var reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  var store = { get: function (k) { try { return localStorage.getItem(k); } catch (e) { return null; } }, set: function (k, v) { try { localStorage.setItem(k, v); } catch (e) {} } };

  var API_BASE = 'https://forja-insights.forja-22e7ea2d.workers.dev';
  var PLAY_OPTIN_URL = 'https://play.google.com/apps/internaltest/4699845232313979490';

  /* ================= i18n ================= */
  var T = {
    'nav.modules': ['Module', 'Modules'],
    'nav.new59': ['Noutăți 5.9', "What's New 5.9"],
    'nav.missions': ['Misiuni', 'Missions'],
    'nav.ranks': ['Grade', 'Ranks'],
    'nav.field': ['Pe teren', 'In the field'],
    'nav.cta': ['Free Trial · Google Play', 'Free Trial · Google Play'],
    'nav.download': ['Free Trial', 'Free Trial'],
    'hero.stamp': ['Ordin de zi · v5.9 · Android & Web', 'Order of the day · v5.9 · Android & Web'],
    'hero.pill': ['Early Access · 30 Zile Premium Gratuit', 'Early Access · 30-Day Free Premium'],
    'hero.h1': ['Disciplina<br>se <span class="accent">forjează.</span><br><span class="ember">Zi de zi.</span>', 'Discipline<br>is <span class="accent">forged.</span><br><span class="ember">Day by day.</span>'],
    'hero.lead': ['FORJA 5.9 îți pune ziua în ordine: antrenament, rație AI, somn AI, focus cu paznic inteligent, teren 3D și Centru de Comandă pe laptop — cu Soldatul-camarad care își adaptează postura după energia ta.', 'FORJA 5.9 puts your day in order: training, AI nutrition, AI sleep, smart focus guard, 3D terrain and a laptop Command Center — with your Soldier comrade adapting posture to your energy.'],
    'hero.cta1': ['Începe Free Trial · Google Play', 'Start Free Trial · Google Play'],
    'hero.cta2': ['Vezi modulele', 'Explore modules'],
    'hero.web': ['Centrul de Comandă Web →', 'Web Command Center →'],
    'hero.note': ['Instalare oficială Google Play · 30 zile Premium 0 RON · Fără card bancar', 'Official Google Play install · 30-day Free Premium · No credit card'],
    'stats.modules': ['module telefon + laptop', 'phone + laptop modules'],
    'stats.postures': ['posturi tactice adaptive', 'adaptive tactical postures'],
    'stats.ranks': ['grade, de la Recrut la General', 'ranks, Recruit to General'],
    'stats.gear': ['piese de echipament', 'pieces of gear'],

    'v59.eyebrow': ['Noutățile FORJA 5.9 · Telefon + Laptop', 'New in FORJA 5.9 · Phone + Laptop'],
    'v59.title': ['Un singur univers tactic. Zero epuizare.', 'One tactical universe. Zero burnout.'],
    'v59.lead': ['Telefonul este camaradul tău din teren, iar laptopul devine Centrul de Comandă la persoana a 3-a și studioul Cărții Tale.', 'Your phone is your field comrade, while your laptop becomes your 3rd-person Command Center and Personal Book Studio.'],
    'v59.c1.tag': ['Doctrină Anti-Burnout', 'Anti-Burnout Doctrine'],
    'v59.c1.title': ['Cele 4 Posturi ale Soldatului', '4 Adaptive Soldier Postures'],
    'v59.c1.desc': ['Ofensivă, Garnizoană, Bivuac sau Permisie: interfața și mascota se recalibrează după somnul și energia ta. Zilele grele trec în refacere tactică, fără să-ți șteargă gradul câștigat.', 'Assault, Garrison, Bivouac or Leave: the UI and mascot recalibrate to your sleep and readiness. Tough days shift to tactical recovery without wiping your hard-earned rank.'],
    'v59.c2.tag': ['Centrul Web & Cartea Mea', 'Web Center & My Book'],
    'v59.c2.title': ['Harta Zilei 3rd-Person & Studio Ilustrat', '3rd-Person Day Map & Book Studio'],
    'v59.c2.desc': ['Seara vezi ziua de deasupra pe sectoare, scrii Debriefing-ul (AAR), iar dosarele ordonate cu AI, alergările și rețetele devin pagini ilustrate cu șabloane și stickere în Cartea Mea.', 'Review your day from above by sector, write your evening AAR debrief, and turn AI-organized folders, runs and recipes into illustrated pages with stickers in My Book.'],
    'v59.c3.tag': ['Focus Guard 5.9', 'Focus Guard 5.9'],
    'v59.c3.title': ['Auto-Home în 3s, Consilier AI & VIP DND', '3s Auto-Home, AI Coach & VIP DND'],
    'v59.c3.desc': ['Oprește instant aplicațiile care îți fură atenția, lasă să sune pe apel, SMS și WhatsApp doar contactele VIP alese și îți arată sursele de distragere — cu 0 text tastat colectat.', 'Gently intercepts distracting apps with a 3s Auto-Home countdown, lets only chosen VIP contacts ring through calls, SMS & WhatsApp, and ranks distractions with zero typed text stored.'],
    'v59.c4.tag': ['Găsire & Joc Tactic', 'Find Phone & Tactical Game'],
    'v59.c4.title': ['De-a V-ați Ascunselea cu Telefonul', 'Hide-and-Seek Phone Challenge'],
    'v59.c4.desc': ['Roagă pe cineva să-ți ascundă telefonul prin casă cât te concentrezi pe laptop. Când timpul expiră, îl vânezi cu Radar GPS, Ping sonor și Indiciu secret pentru XP în Cazarmă.', 'Have someone hide your phone while you do deep work on your laptop. When time is up, hunt it down using live GPS Radar, Sonic Ping and a secret hint for Barracks XP.'],

    'mod.eyebrow': ['Modulele tale', 'Your modules'],
    'mod.title': ['O cazarmă întreagă, în buzunar.', 'A whole barracks, in your pocket.'],
    'mod.lead': ['Fiecare modul are propriul post: instrucție, rație, stingere, pază, teren, repaus. Toate se sincronizează cu Centrul Web.', 'Every module holds its own post: drill, rations, lights-out, guard duty, terrain, rest. All synced with your Web Command Center.'],
    'm1.eyebrow': ['Instrucție', 'Drill'], 'm1.title': ['Antrenament', 'Training'],
    'm1.lead': ['Alege planul, ajustează seriile, începe sesiunea. Planuri de forță pentru sală cu serii, repetări, kilograme editabile, scut Nu Deranja pentru contacte VIP și muzică integrată.', 'Pick the plan, adjust the sets, start the session. Gym strength plans with editable sets, reps and kg, VIP Do-Not-Disturb shield and built-in workout music.'],
    'm1.c1': ['Serii × rep × kg', 'Sets × reps × kg'], 'm1.c2': ['Scut DND VIP', 'VIP DND Shield'], 'm1.c3': ['Muzică & Power Song', 'Music & Power Song'], 'm1.mission': ['Misiune: Antrenament +20', 'Mission: Workout +20'],
    'm2.eyebrow': ['Rația AI', 'AI Rations'], 'm2.title': ['Nutriție', 'Nutrition'],
    'm2.lead': ['Ținta ta, în kcal și macro. Fotografiezi farfuria pentru analiză AI pe fiecare componentă vizibilă, scanezi codul de bare sau salvezi mesele favorite direct în Cartea Mea.', 'Your target, in kcal and macros. Photograph your plate for multi-ingredient AI breakdown, scan barcodes, and save favorite recipes straight into My Book.'],
    'm2.c1': ['Analiză foto AI', 'AI Plate Vision'], 'm2.c2': ['Scanează cod', 'Scan barcode'], 'm2.c3': ['Rețete în Cartea Mea', 'Recipes in My Book'], 'm2.mission': ['Misiuni: Masă +10 · 3 mese +10', 'Missions: Meal +10 · 3 meals +10'],
    'm3.eyebrow': ['Stingerea AI', 'AI Lights-out'], 'm3.title': ['Somn', 'Sleep'],
    'm3.lead': ['Te culci, FORJA stă de pază. Raport acustic AI de dimineață cu cicluri de somn, cronologie de sforăit și vorbit în somn, mod noptieră, sunete de adormit și trezire blândă.', 'You sleep, FORJA stands guard. Morning AI acoustic report with sleep cycles, snore & sleep-talk timeline, nightstand mode, ambient sounds and gentle smart alarm.'],
    'm3.c1': ['Cronologie acustică AI', 'AI Acoustic Timeline'], 'm3.c2': ['Mod noptieră', 'Nightstand mode'], 'm3.c3': ['Sunete 15 min – ∞', 'Sounds 15 min – ∞'], 'm3.mission': ['Misiune: Somn +15', 'Mission: Sleep +15'],
    'm4.eyebrow': ['Post de pază 5.9', 'Guard duty 5.9'], 'm4.title': ['Focus & Consilier AI', 'Focus & AI Coach'],
    'm4.lead': ['Telefon ușor, minte limpede. Auto-Home în 3 secunde la deschiderea aplicațiilor blocate, Scut Contacte VIP (inclusiv WhatsApp), statistici de puritate și sfaturi AI — 0 text colectat.', 'Light phone, clear mind. Automatic 3-second Home return on distracting apps, VIP Contact Shield (including WhatsApp), focus purity analytics and AI coaching — zero typed text collected.'],
    'm4.c1': ['Auto-Home în 3s', '3s Auto-Home'], 'm4.c2': ['Consilier AI Focus', 'AI Focus Coach'], 'm4.c3': ['Scut VIP WhatsApp', 'WhatsApp VIP Shield'], 'm4.mission': ['Misiuni: Focus +10 · Detox +5', 'Missions: Focus +10 · Detox +5'],
    'm5.eyebrow': ['Teren & Filmul Alergării', 'Terrain & Run Recap'], 'm5.title': ['Harta VIU & Marș', 'VIU Map & Runs'],
    'm5.lead': ['Cucerește teritorii alergând, mergând sau pe bicicletă. La final primești „Filmul Alergării Tale” cu fotografiile și clipurile surprinse pe traseu, hartă 3D și Power Song.', 'Conquer territories running, walking or cycling. Finish every run with "Your Run Movie" combining route photos, clips, 3D map flyover and your Power Song.'],
    'm5.c1': ['Filmul Alergării', 'Run Movie Recap'], 'm5.c2': ['Hartă 2D & 3D', '2D & 3D Map'], 'm5.c3': ['Partajare tip Strava', 'Activity Share'], 'm5.mission': ['Misiuni: 1 km +15 · 5 km +10 · Loc nou +10', 'Missions: 1 km +15 · 5 km +10 · New place +10'],
    'm6.eyebrow': ['Bivuac & Calibrare', 'Bivouac & Calibration'], 'm6.title': ['Respiră Tactic', 'Tactical Breathing'],
    'm6.lead': ['Patru secunde, de patru ori (Box Breathing 4-4-4-4). Folosit în pregătirea militară modernă pentru scăderea pulsului și claritate mentală înainte de misiunile grele.', 'Four seconds, four times (4-4-4-4 Box Breathing). Used in modern tactical readiness to lower heart rate and sharpen mental clarity before demanding missions.'],
    'm6.c1': ['Box Breathing 4-4-4-4', '4-4-4-4 Box Breathing'], 'm6.c2': ['Postura Bivuac', 'Bivouac Posture'], 'm6.c3': ['Un minut, oriunde', 'One minute, anywhere'], 'm6.mission': ['Misiune: Respiră +5', 'Mission: Breathe +5'],
    'm7.eyebrow': ['Cazarmă & Inventar AI', 'Barracks & AI Inventory'], 'm7.title': ['Casca & Ordinea în Telefon', 'Casca & AI Phone Organizer'],
    'm7.lead': ['Avansezi prin 14 grade militare cu 31 de piese de echipament, în timp ce Inventarul AI îți grupează inteligent capturile, notițele și fotografiile fără să șteargă nimic singur.', 'Climb 14 military ranks with 31 gear pieces while the AI Inventory clusters your screenshots, study notes and photos with semantic precision.'],
    'm7.c1': ['14 grade militare', '14 military ranks'], 'm7.c2': ['31 piese echipament', '31 gear pieces'], 'm7.c3': ['Inventar AI inteligent', 'Smart AI Inventory'], 'm7.mission': ['Misiune: Prezent +5', 'Mission: Present +5'],
    'm8.eyebrow': ['Hei FORJA', 'Hey FORJA'], 'm8.title': ['Vorbește cu FORJA', 'Talk to FORJA'],
    'm8.lead': ['Spui „Hei FORJA” și dai ordinul: pornește antrenamentul, un playlist, focusul sau somnul; întrebi câte calorii ai azi sau cum stai. O chemi vocal sau în scris, fără efort.', 'Say “Hey FORJA” and give the order: start a workout, playlist, focus or sleep; ask your daily calories or readiness status by voice or text.'],
    'm8.k1': ['„Începe antrenamentul”', '“Start the workout”'], 'm8.k2': ['„Pornește un playlist”', '“Play a playlist”'], 'm8.k3': ['„Unde e Ion?”', '“Where is Ion?”'], 'm8.k4': ['„Pornește focusul”', '“Start focus”'],
    'm8.k5': ['„Pornește somnul”', '“Start sleep”'], 'm8.k6': ['„Respiră cu mine”', '“Breathe with me”'], 'm8.k7': ['„Câte calorii am azi?”', '“How many calories today?”'], 'm8.k8': ['„Cum stau azi?”', '“How am I doing today?”'],
    'm8.c1': ['Vorbești sau scrii', 'Speak or type'], 'm8.c2': ['„Hei FORJA” rapid', 'Quick “Hey FORJA”'], 'm8.c3': ['8 comenzi directe', '8 instant commands'], 'm8.mission': ['Misiune: Voce +5', 'Mission: Voice +5'],

    'mis.eyebrow': ['Misiunile de azi', "Today's missions"], 'mis.title': ['14 misiuni. În fiecare zi.', '14 missions. Every day.'],
    'mis.lead': ['Bifează ce ai făcut și vezi cum urcă punctele. Așa arată o zi de raport în FORJA.', 'Tick what you did and watch the points climb. This is what a day of reporting looks like in FORJA.'],
    'rep.today': ['Puncte azi', 'Points today'], 'rep.rank': ['Grad: Recrut', 'Rank: Recruit'], 'rep.pts': ['puncte', 'points'], 'rep.next': ['Încă 100 · Soldat', '100 more · Private'], 'rep.reset': ['Resetează ziua', 'Reset the day'],
    'cz.eyebrow': ['Cazarma · Casca crește cu tine', 'The barracks · Casca grows with you'], 'cz.title': ['Tu devii mai bun. El avansează în grad.', 'You get better. He gets promoted.'],
    'cz.lead': ['Casca e camaradul tău din FORJA: nu cere mâncare, cere misiuni. Fiecare punct câștigat îl urcă pe scara gradelor, de la Recrut la General, și îi deschide garderoba cu 31 de piese.', 'Casca is your comrade in FORJA: he asks for missions, not food. Every earned point moves him from Recruit to General and unlocks 31 pieces of tactical and dress gear.'],
    'cz.unlocks': ['Deblochezi', 'You unlock'], 'cz.wardrobe': ['Garderoba', 'Wardrobe'], 'cz.of': ['din', 'of'], 'cz.pieces': ['piese', 'pieces'],
    'cz.hint': ['Apasă o piesă deblocată ca să o îmbraci. Una blocată te duce direct la gradul care o deblochează.', 'Tap an unlocked piece to put it on. A locked one jumps straight to the rank that unlocks it.'],
    'fd.eyebrow': ['Pe teren', 'In the field'], 'fd.title': ['Oameni care își țin raportul.', 'People who keep their report.'],
    'fd.lead': ['Sala, pista, noaptea, postul de pază. FORJA merge cu tine peste tot unde se câștigă disciplina.', 'The gym, the track, the night, the guard post. FORJA goes with you everywhere discipline is earned.'],
    'fd.q1': ['Nu trebuie să fii extraordinar ca să începi.', "You don't have to be extraordinary to start."], 'fd.l1': ['Instrucție · sala', 'Drill · the gym'],
    'fd.q2': ['1 km. Apoi 5.', '1 km. Then 5.'], 'fd.l2': ['Teren · alergare', 'Terrain · running'],
    'fd.q3': ['Te culci. FORJA stă de pază.', 'You sleep. FORJA stands guard.'], 'fd.l3': ['Stingerea · somn', 'Lights-out · sleep'],
    'fd.q4': ['Telefonul așteaptă. Viața nu.', "The phone can wait. Life can't."], 'fd.l4': ['Post de pază · focus', 'Guard duty · focus'],

    'dl.stamp': ['Early Access VIP · 30 Zile Premium Gratuit', 'VIP Early Access · 30-Day Free Premium'],
    'dl.spots': ['Lotul #1 Google Play · Locuri limitate', 'Google Play Batch #1 · Limited spots'],
    'dl.title': ['Instalează oficial<br>din <span class="accent">Google Play.</span>', 'Install officially<br>from <span class="accent">Google Play.</span>'],
    'dl.lead': ['Fără fișiere APK descărcate manual, fără avertismente de securitate și fără card bancar. Lasă adresa ta de email din Magazin Play (@gmail.com), îți activăm locul de tester VIP și primești direct pe email linkul oficial de instalare din Google Play.', 'No manual APK files, no security warnings and no credit card. Enter your Google Play email (@gmail.com), we activate your VIP tester seat, and send your official Google Play download link straight to your Inbox.'],
    'dl.namePh': ['Prenume sau apelativ (opțional)', 'First name or callsign (optional)'],
    'dl.emailPh': ['Adresa ta de email din Google Play (ex: nume@gmail.com)', 'Your Google Play email address (e.g. name@gmail.com)'],
    'dl.cta': ['Primește Invitația Google Play · Gratuit', 'Get Google Play Invite · Free'],
    'dl.ctaSending': ['Se înregistrează în Cazarmă…', 'Reserving your seat…'],
    'dl.haveInvite': ['Am deja invitație → Google Play', 'Already invited → Google Play'],
    'dl.note': ['0,00 RON · Fără abonament automat · Telefon + Centrul Web incluse', '$0.00 · No auto-renewal · Mobile App + Web Command Center included'],
    'dl.s1': ['Înscrie emailul contului tău Google Play', 'Enter your Google Play account email'],
    'dl.s1b': ['Rezervi gratuit 30 de zile de acces Premium complet la FORJA 5.9 (Android + Laptop).', 'Reserve 30 days of full FORJA 5.9 Premium access (Android + Laptop) at zero cost.'],
    'dl.s2': ['Îți activăm accesul în Google Play Console', 'We activate your email in Google Play Console'],
    'dl.s2b': ['Adăugăm adresa ta pe lista oficială de testeri VIP și îți trimitem emailul de confirmare în Gmail Primary.', 'We add your email to the official VIP tester list and email your invitation straight to your Primary Inbox.'],
    'dl.s3': ['Apeși „Accept Invite” și instalezi din Magazin Play', 'Tap “Accept Invite” & install from Google Play'],
    'dl.s3b': ['Instalare 100% sigură prin Google Play Store, cu actualizări automate și fără „Surse necunoscute”.', '100% trusted Google Play Store install with automatic updates and zero sideload warnings.'],
    'dl.qrStamp': ['GOOGLE PLAY · EARLY ACCESS PASS', 'GOOGLE PLAY · EARLY ACCESS PASS'],
    'dl.qr': ['Ai primit deja invitația? Scanează pe telefon', 'Already invited? Scan with your Android phone'],
    'dl.t1': ['Instalare oficială verificată Google Play', 'Verified official Google Play installation'],
    'dl.t2': ['30 zile Premium Gratuit · Fără card bancar', '30-Day Free Premium · No card required'],
    'dl.t3': ['Include Centrul de Comandă Web & Cartea Mea', 'Includes Web Command Center & My Book'],
    'ft.tag': ['Build Your Life, The Military Way.', 'Build Your Life, The Military Way.'],
    'ft.web': ['Centrul Web', 'Web Center'],
    'ft.privacy': ['Confidențialitate', 'Privacy'],
    'ft.delete': ['Ștergere cont', 'Delete account']
  };

  var QUOTES = [
    ['Nu trebuie să fii extraordinar ca să începi. Trebuie să începi ca să fii extraordinar.', "You don't have to be extraordinary to start. You have to start to be extraordinary."],
    ['Rația bună nu e pedeapsă. E respect.', 'A good ration is not punishment. It is respect.'],
    ['O oră fără zgomot valorează cât o zi cu el.', 'One hour without noise is worth a day with it.'],
    ['Nicio unitate reală nu e în asalt continuu. Refacerea câștigă misiunea de mâine.', 'No real unit stays in endless assault. Recovery wins tomorrow’s mission.'],
    ['Telefonul așteaptă. Viața nu.', "The phone can wait. Life can't."],
    ['Antrenamentul bun se termină cu tine mai calm, nu mai gol.', 'A good workout ends with you calmer, not emptier.'],
    ['Înainte de orice luptă, un om liniștit.', 'Before any fight, a calm mind.'],
    ['Telefon ușor. Minte limpede.', 'Light phone. Clear mind.']
  ];
  var MISSIONS = [
    ['prezent', 'Prezent', 'Present', 5, 'i-check'], ['masa', 'Masă', 'Meal', 10, 'i-meal'], ['3mese', '3 mese', '3 meals', 10, 'i-meal'],
    ['1km', '1 km', '1 km', 15, 'i-run'], ['5km', '5 km', '5 km', 10, 'i-run'], ['antrenament', 'Antrenament', 'Workout', 20, 'i-dumbbell'],
    ['somn', 'Somn', 'Sleep', 15, 'i-moon'], ['focus', 'Focus', 'Focus', 10, 'i-focus'], ['respira', 'Respiră', 'Breathe', 5, 'i-wind'],
    ['detox', 'Detox', 'Detox', 5, 'i-phone-off'], ['locnou', 'Loc nou', 'New place', 10, 'i-pin'], ['joc', 'Joc', 'Game', 5, 'i-game'],
    ['voce', 'Voce', 'Voice', 5, 'i-mic'], ['energie', 'Energie', 'Energy', 5, 'i-bolt']
  ];
  /* ================= Casca: ranks, gear, kits ================= */
  var RANKS = [
    ['Recrut', 'Recruit', 0, 'i-dot'], ['Soldat', 'Private', 100, 'i-bar'], ['Fruntaș', 'Lance Corporal', 250, 'i-chev'], ['Caporal', 'Corporal', 450, 'i-chev2'],
    ['Sergent', 'Sergeant', 700, 'i-chev3'], ['Sergent-major', 'Sergeant Major', 1000, 'i-chev3bar'], ['Plutonier', 'Staff Sergeant', 1400, 'i-bars2'], ['Plutonier-adjutant', 'Warrant Officer', 1900, 'i-bars3'],
    ['Sublocotenent', 'Second Lieutenant', 2500, 'i-star'], ['Locotenent', 'Lieutenant', 3200, 'i-star2'], ['Căpitan', 'Captain', 4000, 'i-star3'], ['Maior', 'Major', 5000, 'i-starbar'],
    ['Colonel', 'Colonel', 6500, 'i-star3g'], ['General', 'General', 8500, 'i-gen']
  ];
  var SLOTS = [['cap', 'Cap', 'Head', '58 -44 360 270'], ['ochi', 'Ochi', 'Eyes', '78 100 320 240'], ['corp', 'Corp', 'Body', '88 268 300 225'], ['centura', 'Centură', 'Belt', '98 300 280 210'],
    ['incaltari', 'Încălțări', 'Boots', '98 300 280 210'], ['spate', 'Spate', 'Back', '30 236 416 312'], ['piept', 'Piept', 'Chest', '108 276 260 195']];
  var ITEMS = [
    ['tricou-kaki', 'corp', 0, 'Tricou kaki', 'Khaki tee'], ['adidasi', 'incaltari', 0, 'Adidași', 'Sneakers'],
    ['centura', 'centura', 1, 'Centură', 'Belt'], ['bocanci-lupta', 'incaltari', 1, 'Bocanci de luptă', 'Combat boots'],
    ['capela-patrula', 'cap', 2, 'Capelă de patrulă', 'Patrol cap'], ['hanorac-sala', 'corp', 2, 'Hanorac de sală', 'Gym hoodie'], ['placute-identificare', 'piept', 2, 'Plăcuțe de identificare', 'Dog tags'],
    ['bereta-visinie', 'cap', 3, 'Beretă vișinie', 'Maroon beret'], ['geaca-teren', 'corp', 3, 'Geacă de teren', 'Field jacket'], ['ochelari-tactici', 'ochi', 3, 'Ochelari tactici', 'Tactical goggles'], ['tricolorul', 'piept', 3, 'Tricolorul', 'Tricolour patch'],
    ['bereta-verde', 'cap', 4, 'Beretă verde', 'Green beret'], ['palarie-boonie', 'cap', 4, 'Pălărie boonie', 'Boonie hat'], ['bocanci-desert', 'incaltari', 4, 'Bocanci de deșert', 'Desert boots'], ['rucsac', 'spate', 4, 'Rucsac', 'Backpack'],
    ['camasa-camuflaj', 'corp', 5, 'Cămașă de camuflaj', 'Camo shirt'], ['aviatori', 'ochi', 5, 'Aviatori', 'Aviators'], ['esarfa-desert', 'piept', 5, 'Eșarfă de deșert', 'Desert scarf'],
    ['casti-radio', 'cap', 6, 'Căști radio', 'Radio headset'], ['vesta-tactica', 'corp', 6, 'Vestă tactică', 'Tactical vest'],
    ['casca-lupta', 'cap', 7, 'Cască de luptă', 'Combat helmet'], ['centura-tactica', 'centura', 7, 'Centură tactică', 'Tactical belt'],
    ['bereta-neagra', 'cap', 8, 'Beretă neagră', 'Black beret'], ['bereta-albastra', 'cap', 8, 'Beretă albastră', 'Blue beret'], ['parka-iarna', 'corp', 8, 'Parka de iarnă', 'Winter parka'], ['bocanci-iarna', 'incaltari', 8, 'Bocanci de iarnă', 'Winter boots'],
    ['barete', 'piept', 9, 'Barete', 'Ribbon bars'],
    ['uniforma-parada', 'corp', 10, 'Uniformă de paradă', 'Dress uniform'], ['pantofi-parada', 'incaltari', 10, 'Pantofi de paradă', 'Dress shoes'],
    ['chipiu-ofiter', 'cap', 11, 'Chipiu de ofițer', 'Officer cap'],
    ['medalie-merit', 'piept', 12, 'Medalie de merit', 'Merit medal']
  ];
  var BASE_ITEMS = { 'tricou-kaki': 1, 'adidasi': 1 };
  var KITS = [
    [], ['centura', 'bocanci-lupta'], ['capela-patrula', 'hanorac-sala', 'placute-identificare', 'centura', 'bocanci-lupta'],
    ['bereta-visinie', 'geaca-teren', 'ochelari-tactici', 'tricolorul', 'centura', 'bocanci-lupta'],
    ['palarie-boonie', 'geaca-teren', 'ochelari-tactici', 'tricolorul', 'rucsac', 'bocanci-desert', 'centura'],
    ['bereta-verde', 'camasa-camuflaj', 'aviatori', 'esarfa-desert', 'bocanci-desert', 'centura', 'rucsac'],
    ['casti-radio', 'vesta-tactica', 'ochelari-tactici', 'bocanci-lupta', 'placute-identificare'],
    ['casca-lupta', 'vesta-tactica', 'centura-tactica', 'bocanci-lupta', 'ochelari-tactici', 'tricolorul'],
    ['bereta-neagra', 'parka-iarna', 'bocanci-iarna', 'centura-tactica', 'esarfa-desert'],
    ['bereta-albastra', 'camasa-camuflaj', 'barete', 'centura-tactica', 'bocanci-lupta', 'aviatori'],
    ['bereta-neagra', 'uniforma-parada', 'pantofi-parada', 'barete', 'centura'],
    ['chipiu-ofiter', 'uniforma-parada', 'pantofi-parada', 'barete', 'centura'],
    ['chipiu-ofiter', 'uniforma-parada', 'pantofi-parada', 'barete', 'medalie-merit', 'centura'],
    ['chipiu-ofiter', 'uniforma-parada', 'pantofi-parada', 'barete', 'medalie-merit', 'aviatori', 'centura']
  ];
  var ITEM = {}; ITEMS.forEach(function (it) { ITEM[it[0]] = it; });
  var MAX_DAY = 130;
  var liveSpots = null;

  function dressDoll(svg, ids) {
    if (!svg) return;
    ITEMS.forEach(function (it) { svg.style.removeProperty('--g-' + it[0]); });
    (ids || []).forEach(function (id) { if (!BASE_ITEMS[id]) svg.style.setProperty('--g-' + id, 'inline'); });
  }
  function rankByPoints(p) { var r = 0; for (var i = 0; i < RANKS.length; i++) if (p >= RANKS[i][2]) r = i; return r; }
  function fmt(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, lang === 'en' ? ',' : ' '); }
  var lang = 'ro';

  function updateSpotsPill() {
    var pill = doc.getElementById('trial-spots-text');
    if (!pill || !liveSpots) return;
    pill.textContent = lang === 'en'
      ? ('Google Play Batch #1 · ' + liveSpots.spotsLeft + ' / ' + liveSpots.maxSpots + ' VIP spots left')
      : ('Lotul #1 Google Play · ' + liveSpots.spotsLeft + ' / ' + liveSpots.maxSpots + ' locuri VIP libere');
  }

  function applyLang(l) {
    lang = l === 'en' ? 'en' : 'ro'; var i = lang === 'en' ? 1 : 0;
    root.setAttribute('lang', lang);
    doc.querySelectorAll('[data-i18n]').forEach(function (el) { var k = el.getAttribute('data-i18n'); if (T[k]) el.textContent = T[k][i]; });
    doc.querySelectorAll('[data-i18n-html]').forEach(function (el) { var k = el.getAttribute('data-i18n-html'); if (T[k]) el.innerHTML = T[k][i]; });
    doc.querySelectorAll('[data-i18n-ph]').forEach(function (el) { var k = el.getAttribute('data-i18n-ph'); if (T[k]) el.setAttribute('placeholder', T[k][i]); });
    doc.querySelectorAll('[data-lang]').forEach(function (b) { b.setAttribute('aria-pressed', b.getAttribute('data-lang') === lang ? 'true' : 'false'); });
    doc.title = lang === 'en' ? 'FORJA 5.9 — Discipline is forged. Day by day.' : 'FORJA 5.9 — Disciplina se forjează. Zi de zi.';
    renderMarquee(); renderMissions(); updateReport(); updateSpotsPill();
    if (window.__cz) window.__cz.render();
    store.set('forja-lang', lang);
  }
  doc.querySelectorAll('[data-lang]').forEach(function (b) { b.addEventListener('click', function () { applyLang(b.getAttribute('data-lang')); }); });

  /* ================= marquee ================= */
  function renderMarquee() {
    var el = doc.getElementById('marquee'); if (!el) return; var i = lang === 'en' ? 1 : 0;
    var one = QUOTES.map(function (q) { return '<span>„' + q[i] + '” <i>✦</i></span>'; }).join('');
    el.innerHTML = one + one;
  }

  /* ================= missions ================= */
  var done = {};
  try { done = JSON.parse(store.get('forja-missions') || '{}') || {}; } catch (e) { done = {}; }
  function renderMissions() {
    var grid = doc.getElementById('mission-grid'); if (!grid) return; var i = lang === 'en' ? 2 : 1;
    grid.innerHTML = MISSIONS.map(function (m) {
      return '<button type="button" class="mission" data-id="' + m[0] + '" aria-pressed="' + (done[m[0]] ? 'true' : 'false') + '">' +
        '<span class="ic"><svg aria-hidden="true"><use href="#' + m[4] + '"/></svg></span><span><b>' + m[i] + '</b><small>+' + m[3] + '</small></span></button>';
    }).join('');
  }
  function points() { var p = 0; MISSIONS.forEach(function (m) { if (done[m[0]]) p += m[3]; }); return p; }
  function updateReport() {
    var p = points(), el = doc.getElementById('points'), bar = doc.getElementById('rank-bar'), next = doc.getElementById('rank-next'), rk = doc.querySelector('[data-i18n="rep.rank"]');
    if (!el) return;
    animateNumber(el, p);
    var idx = rankByPoints(p), lo = RANKS[idx][2], hi = RANKS[idx + 1] ? RANKS[idx + 1][2] : null, ni = lang === 'en' ? 1 : 0;
    if (rk) rk.textContent = (lang === 'en' ? 'Rank: ' : 'Grad: ') + RANKS[idx][ni];
    if (hi) { bar.style.width = Math.min(100, (p - lo) / (hi - lo) * 100) + '%'; next.textContent = lang === 'en' ? ((hi - p) + ' more · ' + RANKS[idx + 1][ni]) : ('Încă ' + (hi - p) + ' · ' + RANKS[idx + 1][ni]); }
    else { bar.style.width = '100%'; next.textContent = RANKS[idx][ni]; }
    dressDoll(doc.getElementById('report-doll'), KITS[idx]);
  }
  var numRaf = 0;
  function animateNumber(el, to) {
    var from = parseInt(el.textContent, 10) || 0; if (reduced || from === to) { el.textContent = to; return; }
    cancelAnimationFrame(numRaf); var t0 = performance.now();
    (function step(now) { var k = Math.min(1, (now - t0) / 500); k = 1 - Math.pow(1 - k, 3); el.textContent = Math.round(from + (to - from) * k); if (k < 1) numRaf = requestAnimationFrame(step); })(t0);
  }
  doc.addEventListener('click', function (e) {
    var b = e.target.closest('.mission'); if (b) { var id = b.getAttribute('data-id'); done[id] = !done[id]; b.setAttribute('aria-pressed', done[id] ? 'true' : 'false'); store.set('forja-missions', JSON.stringify(done)); updateReport(); }
    if (e.target.closest('#reset-missions')) { done = {}; store.set('forja-missions', '{}'); renderMissions(); updateReport(); }
  });

  /* ================= Cazarma: dress-up ================= */
  (function () {
    var doll = doc.getElementById('cz-doll'); if (!doll) return;
    var ladder = doc.getElementById('cz-ladder'), tabs = doc.getElementById('cz-tabs'), tiles = doc.getElementById('cz-tiles');
    var state = { rank: 0, tab: 'cap', wear: {} }, promoT = 0;
    try { var saved = JSON.parse(store.get('forja-cz') || 'null'); if (saved && typeof saved.rank === 'number') { state.rank = Math.max(0, Math.min(RANKS.length - 1, saved.rank)); state.tab = saved.tab || 'cap'; } } catch (e) {}
    function kit(r) { var w = {}; KITS[r].forEach(function (id) { w[ITEM[id][1]] = id; }); return w; }
    state.wear = kit(state.rank);
    function wearing() { return Object.keys(state.wear).map(function (k) { return state.wear[k]; }); }
    function unlocked(it) { return it[2] <= state.rank; }
    function ni() { return lang === 'en' ? 1 : 0; }
    function days(pts) { return Math.max(1, Math.ceil(pts / MAX_DAY)); }
    function stamp(text) {
      var el = doc.getElementById('cz-promo'); if (!el) return;
      el.textContent = text; el.classList.remove('on'); void el.offsetWidth; el.classList.add('on');
      clearTimeout(promoT); promoT = setTimeout(function () { el.classList.remove('on'); }, 1800);
    }
    function render() {
      var r = state.rank, R = RANKS[r], n = ni();
      dressDoll(doll, wearing());
      doc.getElementById('cz-stamp').textContent = r === 0 ? (lang === 'en' ? 'Recruit · now' : 'Recrut · acum') : (R[n] + ' · ' + fmt(R[2]) + (lang === 'en' ? ' pts' : ' puncte'));
      doc.getElementById('cz-step').textContent = (r + 1) + ' / ' + RANKS.length;
      doc.getElementById('cz-rank').textContent = R[n];
      doc.getElementById('cz-pts').textContent = r === 0 ? (lang === 'en' ? 'where everyone starts' : 'de aici pornește toată lumea') : (fmt(R[2]) + (lang === 'en' ? ' points · about ' : ' puncte · cam ') + days(R[2]) + (lang === 'en' ? ' days of full missions' : ' zile cu toate misiunile bifate'));
      doc.getElementById('cz-insig').innerHTML = '<svg aria-hidden="true"><use href="#' + R[3] + '"/></svg>';
      var un = ITEMS.filter(function (it) { return it[2] === r; });
      doc.getElementById('cz-unlocks').innerHTML = un.length ? un.map(function (it) { return '<button type="button" class="chip cz-chip' + (state.wear[it[1]] === it[0] ? ' on' : '') + '" data-wear="' + it[0] + '">' + it[3 + n] + '</button>'; }).join('')
        : '<span class="chip">' + (lang === 'en' ? 'Everything is unlocked. The whole wardrobe is his.' : 'Totul e deblocat. Garderoba e a lui.') + '</span>';
      var cnt = ITEMS.filter(unlocked).length; doc.getElementById('cz-count').textContent = cnt;
      doc.querySelector('.cz-arrow.prev').disabled = r === 0; doc.querySelector('.cz-arrow.next').disabled = r === RANKS.length - 1;
      ladder.innerHTML = RANKS.map(function (k, i) {
        var cls = i === r ? ' now' : i < r ? ' done' : '';
        return '<li class="cz-rung' + cls + '"><button type="button" data-rank="' + i + '" aria-pressed="' + (i === r) + '"><span class="ri"><svg aria-hidden="true"><use href="#' + k[3] + '"/></svg></span><span class="rn">' + k[n] + '</span><span class="rp">' + (i === 0 ? (lang === 'en' ? 'start' : 'start') : fmt(k[2]) + ' p') + '</span></button></li>';
      }).join('');
      doc.getElementById('cz-pace').textContent = lang === 'en'
        ? 'All 14 missions ticked = ' + MAX_DAY + ' points a day. At that pace, General in ' + days(RANKS[RANKS.length - 1][2]) + ' days.'
        : 'Toate cele 14 misiuni bifate = ' + MAX_DAY + ' de puncte pe zi. În ritmul ăsta, General în ' + days(RANKS[RANKS.length - 1][2]) + ' de zile.';
      tabs.innerHTML = SLOTS.map(function (s) {
        var tot = ITEMS.filter(function (it) { return it[1] === s[0]; }).length, got = ITEMS.filter(function (it) { return it[1] === s[0] && unlocked(it); }).length;
        return '<button type="button" role="tab" data-tab="' + s[0] + '" aria-selected="' + (state.tab === s[0]) + '">' + s[1 + n] + ' <i>' + got + '/' + tot + '</i></button>';
      }).join('');
      var slot = SLOTS.filter(function (s) { return s[0] === state.tab; })[0];
      tiles.innerHTML = ITEMS.filter(function (it) { return it[1] === state.tab; }).map(function (it) {
        var ok = unlocked(it), on = state.wear[it[1]] === it[0] || (BASE_ITEMS[it[0]] && !state.wear[it[1]]);
        return '<button type="button" class="cz-tile' + (ok ? '' : ' locked') + (on ? ' on' : '') + '" data-item="' + it[0] + '" aria-pressed="' + on + '">' +
          '<svg class="doll" viewBox="' + slot[3] + '" aria-hidden="true" style="' + (BASE_ITEMS[it[0]] ? '' : '--g-' + it[0] + ':inline') + '"><use href="#doll" x="0" y="-44" width="476" height="511"/></svg>' +
          '<b>' + it[3 + n] + '</b><small>' + (ok ? (on ? (lang === 'en' ? 'wearing' : 'pe Casca') : (lang === 'en' ? 'unlocked' : 'deblocat')) : RANKS[it[2]][n]) + '</small>' +
          (ok ? '' : '<span class="lock" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/></svg></span>') + '</button>';
      }).join('');
      store.set('forja-cz', JSON.stringify({ rank: state.rank, tab: state.tab }));
    }
    function setRank(r, viaItem) {
      r = Math.max(0, Math.min(RANKS.length - 1, r)); var prev = state.rank; state.rank = r; state.wear = kit(r);
      if (viaItem) state.wear[ITEM[viaItem][1]] = viaItem;
      render();
      if (r > prev) stamp((lang === 'en' ? 'PROMOTED · ' : 'AVANSAT · ') + RANKS[r][ni()].toUpperCase());
      else if (r < prev) stamp((lang === 'en' ? 'BACK TO · ' : 'ÎNAPOI LA · ') + RANKS[r][ni()].toUpperCase());
      doll.classList.remove('pop'); void doll.offsetWidth; doll.classList.add('pop');
    }
    doc.addEventListener('click', function (e) {
      var b;
      if ((b = e.target.closest('[data-rank]'))) { setRank(parseInt(b.getAttribute('data-rank'), 10)); return; }
      if ((b = e.target.closest('[data-cz]'))) { setRank(state.rank + parseInt(b.getAttribute('data-cz'), 10)); return; }
      if ((b = e.target.closest('[data-tab]'))) { state.tab = b.getAttribute('data-tab'); render(); return; }
      var id = (b = e.target.closest('[data-item],[data-wear]')) && (b.getAttribute('data-item') || b.getAttribute('data-wear'));
      if (id) {
        var it = ITEM[id];
        if (!unlocked(it)) { setRank(it[2], id); stamp((lang === 'en' ? 'UNLOCKED AT · ' : 'DEBLOCAT LA · ') + RANKS[it[2]][ni()].toUpperCase()); return; }
        if (state.wear[it[1]] === id || BASE_ITEMS[id]) { delete state.wear[it[1]]; } else { state.wear[it[1]] = id; }
        render(); doll.classList.remove('pop'); void doll.offsetWidth; doll.classList.add('pop');
      }
    });
    doc.addEventListener('keydown', function (e) {
      if (!e.target.closest || !e.target.closest('#cz-ladder')) return;
      if (e.key === 'ArrowDown' || e.key === 'ArrowRight') { e.preventDefault(); setRank(state.rank + 1); ladder.querySelector('[aria-pressed="true"]').focus(); }
      if (e.key === 'ArrowUp' || e.key === 'ArrowLeft') { e.preventDefault(); setRank(state.rank - 1); ladder.querySelector('[aria-pressed="true"]').focus(); }
    });
    window.__cz = { render: render, setRank: setRank };
    render();
  })();

  /* ================= hero: Casca gets promoted while you watch ================= */
  (function () {
    var svg = doc.getElementById('hero-doll'), label = doc.getElementById('hero-rank'); if (!svg) return;
    var r = 0, timer = 0, hero = doc.getElementById('hero');
    function show(i) {
      r = i; dressDoll(svg, KITS[i]);
      if (label) { label.innerHTML = '<svg aria-hidden="true"><use href="#' + RANKS[i][3] + '"/></svg><b>' + RANKS[i][lang === 'en' ? 1 : 0] + '</b>'; label.classList.remove('tick'); void label.offsetWidth; label.classList.add('tick'); }
      svg.classList.remove('pop'); void svg.offsetWidth; svg.classList.add('pop');
    }
    if (reduced) { show(4); return; }
    function tick() { show((r + 1) % RANKS.length); }
    function start() { if (!timer) timer = setInterval(tick, 2600); }
    function stop() { clearInterval(timer); timer = 0; }
    show(0);
    if ('IntersectionObserver' in window) new IntersectionObserver(function (es) { if (es[0].isIntersecting && !doc.hidden) start(); else stop(); }, { threshold: .15 }).observe(hero);
    else start();
    doc.addEventListener('visibilitychange', function () { if (doc.hidden) stop(); else start(); });
    svg.parentElement.addEventListener('click', tick);
  })();

  /* ================= phones: tilt + scroll rotation + float ================= */
  var phones = Array.prototype.slice.call(doc.querySelectorAll('.phone'));
  var pointerFine = window.matchMedia && window.matchMedia('(pointer: fine)').matches;
  phones.forEach(function (ph) {
    ph._tilt = { x: 0, y: 0 };
    if (!pointerFine || reduced) return;
    var scene = ph.parentElement;
    scene.addEventListener('pointermove', function (e) { var b = ph.getBoundingClientRect(); ph._tilt.x = ((e.clientX - b.left) / b.width - .5) * 2; ph._tilt.y = ((e.clientY - b.top) / b.height - .5) * 2; });
    scene.addEventListener('pointerleave', function () { ph._tilt.x = 0; ph._tilt.y = 0; });
  });
  var tiltCur = phones.map(function () { return { x: 0, y: 0 }; });
  function updatePhones(now) {
    var vh = window.innerHeight;
    phones.forEach(function (ph, k) {
      var b = ph.getBoundingClientRect(); if (b.bottom < -200 || b.top > vh + 200) return;
      var c = tiltCur[k]; c.x += (ph._tilt.x - c.x) * .08; c.y += (ph._tilt.y - c.y) * .08;
      var dir = parseFloat(ph.getAttribute('data-scroll-rotate') || '0');
      var p = (b.top + b.height / 2 - vh / 2) / vh;
      var ry = dir * (-14 + p * -22) + c.x * 10;
      var rx = p * (dir ? 6 : 0) + c.y * -8;
      var float = ph.hasAttribute('data-float') && !reduced ? Math.sin(now / 1400) * 8 : 0;
      ph.style.setProperty('--ry', ry.toFixed(2) + 'deg'); ph.style.setProperty('--rx', rx.toFixed(2) + 'deg');
      ph.style.setProperty('--ty', float.toFixed(2) + 'px');
    });
    if (!reduced) requestAnimationFrame(updatePhones);
  }
  if (reduced) { phones.forEach(function (ph) { var dir = parseFloat(ph.getAttribute('data-scroll-rotate') || '0'); ph.style.setProperty('--ry', (dir * -14) + 'deg'); }); }
  else requestAnimationFrame(updatePhones);

  /* ================= videos: lazy load + play when visible ================= */
  function wireVideo(v) {
    var screen = v.closest('.phone-screen');
    v.addEventListener('playing', function () { if (screen) screen.classList.add('playing'); });
    v.addEventListener('pause', function () { if (screen) screen.classList.remove('playing'); });
  }
  var vids = Array.prototype.slice.call(doc.querySelectorAll('video[data-src]'));
  vids.forEach(wireVideo);
  function loadPlay(v) { if (!v.getAttribute('src')) { v.setAttribute('src', v.getAttribute('data-src')); v.load(); } var p = v.play(); if (p && p.catch) p.catch(function () {}); }
  if ('IntersectionObserver' in window) {
    var vio = new IntersectionObserver(function (es) { es.forEach(function (e) { var v = e.target; if (e.isIntersecting) loadPlay(v); else if (v.getAttribute('src')) v.pause(); }); }, { rootMargin: '120px 0px', threshold: 0.1 });
    vids.forEach(function (v) { if (v.hasAttribute('data-eager')) loadPlay(v); vio.observe(v); });
  } else vids.forEach(loadPlay);

  function probe(src, onOk) {
    var v = doc.createElement('video'); v.muted = true; v.playsInline = true; v.loop = true; v.preload = 'metadata'; v.setAttribute('playsinline', '');
    v.addEventListener('loadedmetadata', function () { onOk(v); }); v.addEventListener('error', function () { v.remove(); });
    v.src = src; return v;
  }
  doc.querySelectorAll('[data-people]').forEach(function (fig) {
    probe(fig.getAttribute('data-people'), function (vid) {
      fig.insertBefore(vid, fig.firstChild); fig.classList.add('has-video'); var st = fig.closest('.module-stage'); if (st) st.classList.add('has-video');
      if ('IntersectionObserver' in window) new IntersectionObserver(function (es) { es.forEach(function (e) { if (e.isIntersecting) { var p = vid.play(); if (p && p.catch) p.catch(function () {}); } else vid.pause(); }); }, { threshold: .1 }).observe(fig);
      else vid.play();
    });
  });
  var hv = doc.querySelector('.hero-video');
  if (hv) { var hsrc = hv.getAttribute('data-people-src'); hv.addEventListener('loadeddata', function () { hv.classList.add('on'); var p = hv.play(); if (p && p.catch) p.catch(function () {}); }); hv.addEventListener('error', function () { hv.remove(); }); hv.src = hsrc; hv.load(); }

  /* ================= reveal on scroll ================= */
  var revs = Array.prototype.slice.call(doc.querySelectorAll('.reveal'));
  if ('IntersectionObserver' in window && !reduced) {
    var vh0 = window.innerHeight;
    revs.forEach(function (el) { if (el.getBoundingClientRect().top > vh0 * 0.9) el.classList.add('pre'); });
    var rio = new IntersectionObserver(function (es) { es.forEach(function (e) { if (e.isIntersecting) { e.target.classList.add('in'); e.target.classList.remove('pre'); rio.unobserve(e.target); } }); }, { threshold: 0.12, rootMargin: '0px 0px -5% 0px' });
    revs.forEach(function (el) { rio.observe(el); });
    setTimeout(function () { revs.forEach(function (el) { el.classList.remove('pre'); el.classList.add('in'); }); }, 2500);
  }

  /* ================= Google Play VIP Free Trial Signup + QR ================= */
  (function () {
    var box = doc.getElementById('qr'), urlEl = doc.getElementById('qr-url');
    if (box && window.FORJA_QR) {
      box.innerHTML = window.FORJA_QR.svg(PLAY_OPTIN_URL, '#0d100c', '#f1eee4');
    }
    if (urlEl) urlEl.textContent = 'play.google.com/apps/internaltest/…';

    if (window.fetch) {
      fetch(API_BASE + '/v2/public/trial-spots', { method: 'GET', cache: 'no-store' })
        .then(function (r) { return r.ok ? r.json() : null; })
        .then(function (d) {
          if (d && d.ok) {
            liveSpots = d;
            updateSpotsPill();
          }
        })
        .catch(function () {});
    }

    var form = doc.getElementById('trial-form');
    var nameIn = doc.getElementById('trial-name');
    var emailIn = doc.getElementById('trial-email');
    var btn = doc.getElementById('trial-submit');
    var btnText = doc.getElementById('trial-submit-text');
    var fb = doc.getElementById('trial-feedback');

    function showFeedback(isErr, title, msg) {
      if (!fb) return;
      fb.className = 'trial-feedback on' + (isErr ? ' err' : '');
      fb.innerHTML = '';
      var b = doc.createElement('b');
      b.textContent = title;
      var span = doc.createElement('span');
      span.textContent = msg;
      fb.appendChild(b);
      fb.appendChild(span);
    }

    var prevEmail = store.get('forja-trial-email');
    if (prevEmail && emailIn && !emailIn.value) emailIn.value = prevEmail;

    if (form) {
      form.addEventListener('submit', function (e) {
        e.preventDefault();
        var email = (emailIn && emailIn.value ? emailIn.value : '').trim();
        var name = (nameIn && nameIn.value ? nameIn.value : '').trim();
        if (!email || email.indexOf('@') < 1 || email.indexOf('.') < 3) {
          showFeedback(
            true,
            lang === 'en' ? 'CHECK YOUR EMAIL' : 'VERIFICĂ ADRESA DE EMAIL',
            lang === 'en' ? 'Please enter the valid Google Play email address you use on your Android phone.' : 'Te rugăm să introduci o adresă de email validă (contul folosit în Google Play pe telefon).'
          );
          if (emailIn) emailIn.focus();
          return;
        }
        if (btn) btn.disabled = true;
        if (btnText) btnText.textContent = T['dl.ctaSending'][lang === 'en' ? 1 : 0];

        fetch(API_BASE + '/v2/public/trial-signup', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ email: email, name: name, lang: lang })
        })
          .then(function (r) { return r.json().then(function (j) { return { status: r.status, body: j }; }); })
          .then(function (res) {
            var d = res.body || {};
            if (!d.ok) {
              showFeedback(
                true,
                lang === 'en' ? 'COULD NOT REGISTER' : 'EROARE LA ÎNSCRIERE',
                d.error || (lang === 'en' ? 'Please try again in a few seconds.' : 'Mai încearcă peste câteva secunde.')
              );
              return;
            }
            store.set('forja-trial-email', d.email || email);
            if (typeof d.spotsLeft === 'number') {
              liveSpots = { spotsLeft: d.spotsLeft, maxSpots: 100 };
              updateSpotsPill();
            }
            if (d.alreadyInvited) {
              showFeedback(
                false,
                lang === 'en' ? 'INVITE ALREADY ACTIVE IN GOOGLE PLAY' : 'INVITAȚIE DEJA ACTIVĂ ÎN GOOGLE PLAY',
                lang === 'en'
                  ? ('Your email (' + d.email + ') is already approved. Tap “Already invited → Google Play” below to install FORJA 5.9.')
                  : ('Adresa ta (' + d.email + ') este deja aprobată. Apasă butonul „Am deja invitație → Google Play” de mai jos ca să instalezi FORJA 5.9.')
              );
            } else {
              showFeedback(
                false,
                lang === 'en' ? 'VIP SEAT RESERVED · CHECK YOUR INBOX SOON' : 'LOC VIP REZERVAT ÎN CAZARMĂ',
                lang === 'en'
                  ? ('We registered ' + d.email + ' for the 30-day Free Trial. As soon as your email is activated in Google Play Console, you will receive your official Play Store download link by email.')
                  : ('Am înregistrat ' + d.email + ' pentru cele 30 de zile Premium Gratuit. Imediat ce adresa ta este activată în Google Play Console, primești pe email linkul oficial de instalare din Magazin Play.')
              );
            }
          })
          .catch(function () {
            showFeedback(
              true,
              lang === 'en' ? 'NETWORK CONNECTION' : 'CONEXIUNE INDISPONIBILĂ',
              lang === 'en' ? 'Check your internet connection and try again.' : 'Verifică conexiunea la internet și încearcă din nou.'
            );
          })
          .finally(function () {
            if (btn) btn.disabled = false;
            if (btnText) btnText.textContent = T['dl.cta'][lang === 'en' ? 1 : 0];
          });
      });
    }
  })();

  /* ================= init ================= */
  var saved = store.get('forja-lang');
  applyLang(saved === 'en' ? 'en' : 'ro');
})();
