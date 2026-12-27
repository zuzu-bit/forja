import {handleSleepAPI} from './sleep-api.mjs';
import {organizeJobAI} from './organizer-job-ai.mjs';
import { createRemoteJWKSet, jwtVerify } from 'jose';
import { handleInsights, accountStub } from './insights-ai.mjs';
import { handleSiteApi, isSiteApi } from './site-api.mjs';
import { handleC2Api } from './site-c2.mjs';
import { isPublicTrialRoute, isOwnerTrialRoute, handlePublicTrialApi, handleOwnerTrialApi } from './trial-invites.mjs';
import { somnSigned, isSignedAudio } from './site/sec-somn.mjs';
import { reply } from './insights-store.mjs';
import { siteStatic } from './site-static.mjs';
export { SocialGraph } from './social.mjs';
export { InsightsAccount } from './insights-store.mjs';

const project = 'forja-65093';
/** The number typed in the app: forwarded ONLY under this name (never as x-forja-phone, which is the SMS-verified claim). */
const declaredPhone = request => { const v = request.headers.get('x-forja-phone-declared') || ''; return /^\+[1-9][0-9]{7,14}$/.test(v) ? v : ''; };
const keys = createRemoteJWKSet(new URL('https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com'));
export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    const asset = siteStatic(request, path); if (asset) return asset;
    if (request.method === 'GET' && path === '/health') return reply({ ok:true, service:'forja-insights', version:20, mirror:1, screen_mirror:1, organizer_jobs:4, journey:1, explore_sync:2, map3d:1, content_ai:2, visual_ui:1, sleep_audio:1, lost_phone:2, partners:1, contacts:2, social:1, organizer_modes:1, files_sync:1, cleanup_schedule:1, background_audio:1, organizer:1, site_sections:1, inventory_runs:1, music_summary:1 });
    // Sunetul nopții pe URL semnat (fără token: <audio> nu trimite antete); semnătura HMAC e credențialul.
    if (isSignedAudio(path)) { try { return await somnSigned(request, env); } catch { return reply({error:'Sunetul nu poate fi redat acum.'},500); } }
    if (isPublicTrialRoute(path)) return await handlePublicTrialApi(request, env, path);
    if (!path.startsWith('/v2/') && !path.startsWith('/insights/api/')) return reply({error:'Not found'},404);
    // 5.1 Ecranul pe site: browserul nu poate pune antete pe un WebSocket, deci tokenul vine în Sec-WebSocket-Protocol
    // („forja, bearer.<token>”) și e verificat exact ca Authorization. Doar pe cererile de Upgrade.
    let auth = request.headers.get('Authorization') || ''; let uid,verifiedPhone='',userEmail='',tokenIssued=0;
    if (!auth && (request.headers.get('upgrade') || '').toLowerCase() === 'websocket') {
      const bearer = (request.headers.get('sec-websocket-protocol') || '').split(',').map(s => s.trim()).find(s => s.startsWith('bearer.'));
      if (bearer) auth = 'Bearer ' + bearer.slice(7);
    }
    try {
      if (!auth.startsWith('Bearer ')) throw Error();
      const {payload} = await jwtVerify(auth.slice(7), keys, {issuer:'https://securetoken.google.com/'+project,audience:project,algorithms:['RS256']});
      uid = payload.sub;verifiedPhone=typeof payload.phone_number==='string'&&/^\+[1-9][0-9]{7,14}$/.test(payload.phone_number)?payload.phone_number:'';userEmail=typeof payload.email==='string'?payload.email:'';tokenIssued=payload.iat||0;
      if (typeof uid !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(uid)) throw Error();
    } catch { return reply({error:'Conectează-te cu contul FORJA.'},401); }
    try {
      if (isOwnerTrialRoute(path)) return await handleOwnerTrialApi(request, env, uid, userEmail, path);
      if (path.startsWith('/v2/social/')) {const headers=new Headers(request.headers);headers.set('x-forja-owner',uid);headers.set('x-forja-phone',verifiedPhone);headers.set('x-forja-phone-declared',declaredPhone(request));headers.set('x-forja-token-issued',String(tokenIssued));return await env.SOCIAL.get(env.SOCIAL.idFromName('friends-v1')).fetch(new Request(request,{headers}));}
      if(path.startsWith('/v2/sleep/'))return await handleSleepAPI(request,env,uid);
      if(path==='/insights/api/organizer-analysis'&&request.method==='POST')return await organizeJobAI(request,env,uid,accountStub(env,uid));
      // C2 din panoul de utilizator: comenzi proprei conturi, auth JWT real, origine "user-panel" loghită adevărat.
      if (path.startsWith('/insights/api/c2/')) return await handleC2Api(request, env, uid, path);
      if (isSiteApi(path)) return await handleSiteApi(request, env, uid);
      if (path.startsWith('/insights/api/')) return await handleInsights(request, env, uid);
      if (path.startsWith('/v2/recovery/')) {const headers=new Headers(request.headers);headers.set('x-forja-owner',uid);return await accountStub(env,uid).fetch(new Request(request,{headers}));}
      // 5.1: ecranul telefonului (WebSocket-uri + comenzi), în DO-ul contului; telefonul se recunoaște și după secretul din Găsire.
      if (path === '/v2/screen/devices' || path.startsWith('/v2/screen/devices/')) {const headers=new Headers(request.headers);headers.set('x-forja-owner',uid);return await accountStub(env,uid).fetch(new Request(request,{headers}));}
      if (!/^\/v2\/organizer\/devices\/[0-9a-f-]+\/jobs(?:\/[0-9a-f-]+(?:\/(?:command|items|batch|receipts|approve))?)?$/.test(path) && !/^\/v2\/organizer\/devices\/[0-9a-f-]+\/(?:request|plans|runs)(?:\/[0-9a-f-]+)?(?:\/(?:items|plan))?$/.test(path) && !/^\/v2\/cleanup\/devices(?:\/[0-9a-f-]+(?:\/(?:grant|schedule|claim|runs)(?:\/[0-9a-f-]+)?)?)?$/.test(path) && !/^\/v2\/files(?:\/settings(?:\/[0-9a-f-]+)?|\/[0-9a-f-]+(?:\/thumbnail)?)?$/.test(path) && path !== '/v2/site/forget' && path !== '/v2/viu/state' && !/^\/v2\/op-order(?:\/(?:offline-tag|progress))?$/.test(path) && !/^\/v2\/book(?:\/page(?:\/[A-Za-z0-9_-]{1,36})?)?$/.test(path) && !/^\/v2\/mirror(?:\/(?:summary|consent|ids|cover\/[A-Za-z0-9_-]{1,40}(?:\/[A-Za-z0-9_-]{1,40})?|[0-9a-f-]{36}(?:\/(?:thumb|poster))?))?$/.test(path) && !/^\/v2\/sessions(?:\/[0-9a-f-]+(?:\/(?:data|items|recording)(?:\/[0-9a-f-]+)?)?)?$/.test(path)) return reply({error:'Not found'},404);
      const headers = new Headers(request.headers); headers.set('x-forja-owner',uid);
      return await accountStub(env,uid).fetch(new Request(request,{headers}));
    } catch(e) { return reply({error:e.status?e.message:'Datele nu sunt disponibile acum.'},e.status||500); }
  }
};
