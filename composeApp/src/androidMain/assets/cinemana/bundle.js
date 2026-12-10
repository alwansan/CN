const modules = {}; const factories = {}; function require(id) { if(!modules[id]) { const exports={}; modules[id]=exports; factories[id](exports); } return modules[id]; }
const createHash = () => { let s=''; return {update(v){s+=v;return this;},digest(){return __cinema_hash(JSON.stringify(s));}};};
const Buffer={from(v){return {toString(){return __cinema_base64(String(v));}};}};
const join=(...v)=>v.join('/'); const mkdir=async()=>{};
const readFile=async p=>__cinema_file('read',p,''); const writeFile=async(p,v)=>__cinema_file('write',p,String(v)); const rename=async(a,b)=>__cinema_file('rename',a,b);
class URL {constructor(v){const m=/^(https?):\/\/([^/;?#]+)([^?#]*)(?:\?([^#]*))?(?:#.*)?$/.exec(String(v));if(!m)throw Error('Invalid URL');this.protocol=m[1]+':';this.hostname=m[2].split(':')[0];this.origin=m[1]+'://'+m[2];this.pathname=m[3]||'/';this.href=String(v);this.username=m[2].includes('@')?'invalid':'';this.password='';this.searchParams={get:k=>{for(const p of (m[4]||'').split('&')){const a=p.split('=');if(decodeURIComponent(a[0])===k)return decodeURIComponent(a.slice(1).join('='));}return null;}};}}
factories['errors'] = exports => {
class AddonError extends Error {
  constructor(code, message, status = 502, details) {
    super(message); this.name = 'AddonError'; this.code = code; this.status = status; this.details = details;
  }
}
function assert(condition, code, message, status = 400) {
  if (!condition) throw new AddonError(code, message, status);
}

Object.assign(exports,{AddonError,assert});
};
factories['cache'] = exports => {
class AsyncCache {
  constructor(max = 128) { this.max=max; this.items=new Map(); this.pending=new Map(); }
  async get(key, ttl, load) {
    const cached=this.items.get(key);
    if (cached && cached.expires>Date.now()) { this.items.delete(key); this.items.set(key,cached); return cached.value; }
    if (this.pending.has(key)) return this.pending.get(key);
    const promise=Promise.resolve().then(load).then(value=>{
      this.items.set(key,{value,expires:Date.now()+ttl});
      while(this.items.size>this.max) this.items.delete(this.items.keys().next().value);
      return value;
    }).finally(()=>this.pending.delete(key));
    this.pending.set(key,promise); return promise;
  }
  clear() { this.items.clear(); }
}

Object.assign(exports,{AsyncCache});
};
factories['api'] = exports => {
const { AddonError, assert }=require('errors');
const nativeId = value => { assert(/^[1-9][0-9]*$/.test(String(value)), 'IDENTITY', 'Invalid native ID'); return String(value); };
const nativeRef = value => { const ref=String(value??'').trim(); assert(ref && ref!=='null' && ref.length<=200, 'IDENTITY','Invalid native section ID'); return ref; };
class CinemanaApi {
  constructor(config, { fetchImpl = undefined, log = () => {} } = {}) {
    this.config = config; this.fetch = fetchImpl; this.log = log; this.inflight = new Map();
  }
  async get(path,query={}) { return JSON.parse(await __cinema_get(path,JSON.stringify(query))); }
  categories() { return this.get('categories'); }
  recommendations(id) {
    const movieId = Number(nativeId(id));
    assert(Number.isSafeInteger(movieId), 'IDENTITY', 'Invalid recommendation ID');
    return __cinema_recommend(movieId).then(JSON.parse);
  }
  home(language, level) { return this.get(`videoGroups/lang/${language}/level/${level}`); }
  collections(level) { return this.get(`collectionsId/level/${level}`); }
  collection(id, level) { return this.get(`getCollection/collectionID/${encodeURIComponent(nativeRef(id))}/level/${level}`); }
  banner(level) { return this.get(`banner/level/${level}`); }
  newly(level) { return this.get(`newlyVideosItems/level/${level}/offset/12/`); }
  details(id) { return this.get(`allVideoInfo/id/${nativeId(id)}`); }
  episodes(id) { return this.get(`videoSeason/id/${nativeId(id)}`); }
  transcodes(id) { return this.get(`transcoddedFiles/id/${nativeId(id)}`); }
  group(id, level, page, count = 12) { return this.get('videoListPagination',{groupID:nativeRef(id),level,page,itemsPerPage:count}); }
  catalog({ type, category, lang, sort, page, level }) { return this.get('video/V/2', {categoryNb:category,videoKind:type==='movie'?'1':'2',langNb:lang,sortParam:sort,itemsPerPage:30,pageNumber:page,level}); }
  search({ type, query, staff, year, category, rating, page, level }) { return this.get('AdvancedSearch',{videoTitle:query,staffTitle:staff,type:type==='movie'?'movies':'series',year,category_id:category,star:Number(rating)>0?rating:undefined,page,level}); }
  staff(id, level) { return this.get(`staff/actorID/${nativeId(id)}/level/${level}`); }
  comments(id) { return this.get(`videoComment/id/${nativeId(id)}`); }
}

Object.assign(exports,{nativeId,nativeRef,CinemanaApi});
};
factories['mapping'] = exports => {

const { assert }=require('errors');
const { nativeId }=require('api');
const PREFIX = 'alwan.cinemana:';
const encodeId = id => PREFIX + nativeId(id);
function decodeId(id) { assert(typeof id === 'string' && id.startsWith(PREFIX), 'IDENTITY', 'Foreign media ID', 404); return nativeId(id.slice(PREFIX.length)); }
const text = value => value === undefined || value === null ? '' : String(value).trim();
const array = value => Array.isArray(value) ? value : [];
const localized = (row, key, language = 'ar') => text(row?.[`${language}_${key}`]) || text(row?.[`${language==='ar'?'en':'ar'}_${key}`]) || text(row?.[key]);
const mediaType = row => text(row.kind) === '1' ? 'movie' : text(row.kind) === '2' ? 'series' : undefined;
function httpUrl(value) {
  try { const url = new URL(text(value)); return ['http:','https:'].includes(url.protocol) && !url.username && !url.password ? url.href : undefined; } catch { return undefined; }
}
const compact = object => Object.fromEntries(Object.entries(object).filter(([,value]) => value !== undefined && value !== ''));
const names = (row, key) => [...new Set(array(row[key]).map(item => text(item.name)).filter(Boolean))];
function castMember(row) {
  const name = text(row?.name);
  if (!name) return undefined;
  const native = text(row.nb);
  return compact({
    name,
    cinemanaId: /^[1-9][0-9]*$/.test(native) ? encodeId(native) : undefined,
    photo: httpUrl(row.staff_img_medium_thumb) || httpUrl(row.staff_img_thumb) || httpUrl(row.staff_img),
    character: text(row.character),
  });
}

function personDetail(id, row, opts) {
  const name = text(row?.title);
  assert(name && Array.isArray(row.items), 'UPSTREAM_SHAPE', 'Invalid Cinemana staff profile', 502);
  const credits = new Map();
  for (const item of row.items) {
    if (!item || typeof item !== 'object') continue;
    const parent = text(item.rootSeries);
    const useParent = mediaType(item) === 'series' && /^[1-9][0-9]*$/.test(parent) && parent !== text(item.nb);
    const title = preview(useParent ? {...item, nb:parent, rootSeries:'0'} : item, opts);
    if (!title) continue;
    const key = `${title.type}:${title.id}`;
    if (!credits.has(key) || !useParent) credits.set(key, title);
  }
  return {
    person: compact({
      id: encodeId(id),
      name,
      role: text(row.role),
      photo: httpUrl(row.imgMediumThumbObjUrl) || httpUrl(row.imgThumbObjUrl) || httpUrl(row.imgObjUrl),
      originalPhoto: httpUrl(row.imgObjUrl),
    }),
    metas: [...credits.values()],
  };
}

function isoDate(value) {
  const raw = text(value); if (!/^\d{4}-\d{2}-\d{2}(?:$|[ T])/.test(raw)) return undefined;
  let candidate = raw.replace(' ', 'T'); if (candidate.length === 10) candidate += 'T00:00:00Z';
  else if (!/(Z|[+-]\d{2}:?\d{2})$/.test(candidate)) candidate += 'Z';
  const date = new Date(candidate); return Number.isFinite(date.getTime()) ? date.toISOString() : undefined;
}
function preview(row, opts) {
  if (!row || typeof row !== 'object' || !mediaType(row) || !/^[1-9][0-9]*$/.test(text(row.nb))) return undefined;
  const seconds = Number(row.duration);
  return compact({
    id:encodeId(row.nb),type:mediaType(row),name:localized(row,'title',opts.language) || `Cinemana #${row.nb}`,
    poster:httpUrl(row.imgMediumThumbObjUrl) || httpUrl(row.imgObjUrl) || httpUrl(row.imgThumbObjUrl),posterShape:'poster',
    background:httpUrl(row.imgObjUrl),description:localized(row,'content',opts.language),releaseInfo:text(row.year),
    imdbRating:/^(?:10(?:\.0+)?|[0-9](?:\.[0-9]+)?)$/.test(text(row.stars)) ? text(row.stars) : undefined,
    imdb_id:/tt\d+/.exec(text(row.imdbUrlRef))?.[0],
    genres:[...new Set(array(row.categories).map(category=>localized(category,'title',opts.language)).filter(Boolean))],
    runtime:Number.isFinite(seconds) && seconds>0 ? `${Math.round(seconds/60)} min` : undefined,
    language:localized(row.videoLanguages,'title',opts.language),
    cinemana:{nativeId:text(row.nb),rootSeries:text(row.rootSeries),episode:text(row.episodeNummer),season:text(row.season),isSpecial:text(row.isSpecial)},
  });
}
function meta(row, episodes, opts) {
  const result = preview(row,opts); assert(result,'UPSTREAM_SHAPE','Invalid Cinemana detail',502);
  result.originalArtwork = httpUrl(row.imgObjUrl);
  result.cast = names(row,'actorsInfo'); result.director = names(row,'directorsInfo'); result.writer = names(row,'writersInfo');
  result.app_extras = { cast: array(row.actorsInfo).map(castMember).filter(Boolean) };
  result.website = httpUrl(row.imdbUrlRef);
  result.released = isoDate(row.publishDate);
  const trailer = text(row.trailer);
  let youtube;
  try { const url = new URL(trailer); if (/^(www\.|m\.)?youtube\.com$/.test(url.hostname)) youtube=url.searchParams.get('v'); else if (url.hostname==='youtu.be') youtube=url.pathname.slice(1); } catch { if (/^[A-Za-z0-9_-]{11}$/.test(trailer)) youtube=trailer; }
  if (youtube && /^[A-Za-z0-9_-]{11}$/.test(youtube)) result.trailers = [{source:youtube,type:'Trailer'}];
  result.cinemana = { ...row, nativeId:text(row.nb) }; // Lossless source fields, including cast images, skips, and all translation variants.
  result.cinemanaSkipIntervals = skipIntervals(row);
  if (result.type==='series') {
    result.cinemanaSeriesId = result.id;
    const seen = new Set(); const rejected = [];
    result.videos = array(episodes).flatMap(episode => {
      const root = text(episode.rootSeries), id = text(episode.nb);
      if ((root && root!=='0' && root!==text(row.nb)) || !/^[1-9][0-9]*$/.test(id)) { rejected.push(id); return []; }
      const season = Number(episode.season), number = Number(episode.episodeNummer);
      if (text(episode.season)==='' || text(episode.episodeNummer)==='' || !Number.isSafeInteger(season) || !Number.isSafeInteger(number) || season<0 || number<0 || seen.has(id)) { rejected.push(id); return []; }
      seen.add(id); const released = isoDate(episode.publishDate);
      return [compact({id:encodeId(id),season,episode:number,
        title:text(episode[`custom_${opts.language}_title`]) || localized(episode,'title',opts.language) || (opts.language==='ar'?`الحلقة ${number}`:`Episode ${number}`),
        released:released || '1970-01-01T00:00:00.000Z',available:true,
        thumbnail:httpUrl(episode.imgMediumThumbObjUrl) || httpUrl(episode.imgObjUrl),overview:localized(episode,'content',opts.language),
        cinemanaSkipIntervals:skipIntervals(episode),
        cinemana:{...episode,releaseDateUnknown:!released,releaseDateTimezone:released?'UTC assumed for timezone-less API values':undefined},
      })];
    }).sort((a,b)=>a.season-b.season || a.episode-b.episode);
    const seasonPreviews = {};
    for (const video of result.videos) {
      if (Object.hasOwn(seasonPreviews, video.season)) continue;
      const representative = video.id === result.id ? row : video.cinemana;
      const art = httpUrl(representative.imgObjUrl);
      const presentation = preview({...representative, kind:'2'}, opts);
      seasonPreviews[video.season] = compact({
        episodeId:video.id, background:art, poster:presentation?.poster,
        description:presentation?.description, releaseInfo:presentation?.releaseInfo,
        runtime:presentation?.runtime, imdbRating:presentation?.imdbRating,
      });
    }
    result.cinemanaSeasonPreviews = seasonPreviews;
    result.cinemana.rejectedEpisodeIds = rejected;
    result.cinemana.nativeEpisodes = episodes;
  }
  return compact(result);
}
function skipIntervals(row) {
  const native = row?.skippingDurations;
  const starts = Array.isArray(native?.start) ? native.start : [native?.start];
  const ends = Array.isArray(native?.end) ? native.end : [native?.end];
  const seconds = value => /^(?:\d+(?:\.\d+)?|\.\d+)$/.test(text(value).trim()) ? Number(value) : NaN;
  const intervals = new Map();
  for (const segment of [...array(row?.introSkipping), ...starts.map((start, index) => ({ start, end: ends[index] }))]) {
    const start = seconds(segment?.start), end = seconds(segment?.end);
    if (Number.isFinite(start) && Number.isFinite(end) && start >= 0 && end > start) {
      intervals.set(`${start}:${end}`, { start, end });
    }
  }
  return [...intervals.values()].sort((a, b) => a.start - b.start || a.end - b.end);
}
function subtitleLanguage(name) {
  const label = name.normalize('NFKC').replace(/[\u064b-\u065f\u0670]/g,'').toLowerCase();
  const languages = [
    ['ara',/عرب|arab/],['eng',/إنك|انك|إنج|انج|english|\beng\b/],['tur',/ترك|turkish|\btur\b/],
    ['fra',/فرنس|french|\bfre\b|\bfra\b/],['spa',/إسبان|اسبان|spanish|\bspa\b/],['deu',/ألمان|المان|german|\bger\b|\bdeu\b/],
    ['fas',/فارس|persian|farsi/],['kor',/كور|korean/],['jpn',/يابان|japanese/],['rus',/روس|russian/],['hin',/هند|hindi/],['ita',/إيطال|ايطال|italian/],['por',/برتغال|portuguese/],['zho',/صين|chinese/],['urd',/أردو|اردو|urdu/],
  ];
  return languages.find(([,match])=>match.test(label))?.[0] || 'und';
}
function subtitles(row, opts) {
  const records = array(row.translations).filter(sub => sub && typeof sub === 'object');
  const origin = records.map(sub => httpUrl(sub.file)).find(Boolean)
    || [row.arTranslationFilePath, row.enTranslationFilePath].map(httpUrl).find(Boolean);
  function legacyFile(path, filename) {
    const named = text(filename);
    // Older detail rows may contain only a sibling filename beside the absolute Arabic path.
    return httpUrl(path) || httpUrl(named) || (origin && /^[^/\\?#]+\.(srt|ass|ssa|vtt)$/i.test(named)
      ? new URL(origin).origin + new URL(origin).pathname.replace(/[^/]*$/, '') + encodeURIComponent(named)
      : undefined);
  }
  const legacy = [
    {id:'legacy-ar', name:'arabic', type:'ar', file:legacyFile(row.arTranslationFilePath,row.arTranslationFile)},
    {id:'legacy-en', name:'english', type:'en', file:legacyFile(row.enTranslationFilePath,row.enTranslationFile)},
    {id:'legacy-sp', name:'special', type:'sp', file:legacyFile(row.spTranslationFilePath,row.spTranslationFile)},
  ];
  const unique = new Set();
  const files = new Set();
  return [...records, ...legacy].flatMap(sub => {
    const raw = text(sub.file || sub.url);
    const url = httpUrl(raw) || (origin && /^\/(?!\/)/.test(raw) ? httpUrl(new URL(origin).origin + raw) : undefined);
    if (!url) return [];
    const parsed = new URL(url);
    const pathFormat = /\.(srt|ass|ssa|vtt)$/i.exec(parsed.pathname)?.[1]?.toLowerCase();
    const declared = text(sub.extention || sub.extension || sub.format).toLowerCase().replace(/^\./,'');
    const extension = pathFormat || (/^(srt|ass|ssa|vtt)$/.test(declared) ? declared : undefined);
    if (!extension || (opts.hideVtt !== false && extension === 'vtt')) return [];
    const native = text(sub.type).toLowerCase();
    const rawLabel = text(sub.name || sub.label);
    const label = rawLabel || ({ar:'Arabic',en:'English',sp:'Special'})[native] || (opts.language==='ar'?'ترجمة':'Subtitle');
    const explicit = text(sub.language || sub.lang).toLowerCase().replace(/_/g,'-');
    const languageCode = explicit.split('-')[0];
    const codes = {ar:'ara',en:'eng',tr:'tur',fr:'fra',es:'spa',de:'deu',fa:'fas',ko:'kor',ja:'jpn',ru:'rus',hi:'hin',it:'ita',pt:'por',zh:'zho',ur:'urd',id:'ind',vi:'vie',th:'tha',ms:'msa',uk:'ukr'};
    const inferred = subtitleLanguage(label);
    const language = codes[languageCode] || codes[native] || (/^[a-z]{3}$/.test(languageCode) ? languageCode : inferred);
    // Only deduplicate the fallback. A CDN signature changes the URL but
    // the legacy sibling is still the same file, often with no signature.
    let pathname = parsed.pathname;
    try { pathname = decodeURI(pathname); } catch {}
    const fileKey = [parsed.origin,pathname,language,extension].join('\0');
    if (legacy.includes(sub) && files.has(fileKey)) return [];
    files.add(fileKey);
    const digest = createHash('sha256').update([text(row.nb),text(sub.id),text(sub.type),text(sub.extention),rawLabel || label,text(sub.id)?parsed.origin+parsed.pathname:url].join('\0')).digest('hex').slice(0,20);
    if (unique.has(digest)) return [];
    unique.add(digest);
    const enhanced = /محسن|enhanc|improv/i.test(label.normalize('NFKC').replace(/[\u064b-\u065f\u0670]/g,''));
    // Nuvio currently ignores label/name and renders lang. A descriptive lang is
    // explicitly accepted by Stremio for values outside ISO639-2. ISO mode keeps
    // language matching intact for clients that honor the standard label field.
    const lang = opts.subtitleMode==='labels' && (enhanced || language==='und') ? (enhanced&&language==='ara'&&!/عرب/.test(label)?'عربية محسنة':label) : language;
    const title = native === 'sp' && !rawLabel ? 'Special' : label;
    return [{id:`${PREFIX}subtitle:${digest}`,url,lang,label:title,name:title,
      cinemana:{nativeId:text(sub.id),nativeType:text(sub.type),extension,language,enhanced}}];
  });
}
function streams(id, rows, detail, opts, config) {
  const cinemanaSkipIntervals = skipIntervals(detail);
  const subs = subtitles(detail,opts); const seen = new Set();
  const result = array(rows).flatMap(row=>{
    const url = httpUrl(row.videoUrl); if (!url) return [];
    const identity = [url,text(row.container),text(row.resolution),text(row.name)].join('\0');
    if (seen.has(identity)) return []; seen.add(identity);
    const resolution = text(row.resolution) || text(row.name) || 'Original';
    const height = Number(/(?:^|\D)(\d{3,4})(?:p|\D|$)/i.exec(resolution)?.[1] || (/4k/i.test(resolution)?2160:0));
    const container = text(row.container); const title = [resolution,container,text(row.name)].filter(Boolean).join(' • ');
    const mediaHeaders = config.mediaHeaders || {};
    return [{url,name:`سينمانا • ${resolution}`,title,description:title,subtitles:subs,cinemanaSkipIntervals,
      behaviorHints:compact({notWebReady:new URL(url).protocol!=='https:' || !/\.mp4$/i.test(new URL(url).pathname) || Object.keys(mediaHeaders).length>0,
        bingeGroup:`${PREFIX}${resolution}:${container}`,filename:text(row.transcoddedFileName) || new URL(url).pathname.split('/').pop(),
        proxyHeaders:Object.keys(mediaHeaders).length?{request:mediaHeaders}:undefined}),
      cinemana:{...row,nativeId:text(id),height},
    }];
  });
  if (opts.quality!=='all') {
    const wanted=Number(opts.quality),heights=[...new Set(result.map(s=>s.cinemana.height).filter(h=>h>0))].sort((a,b)=>a-b);
    const chosen=heights.find(h=>h>=wanted) ?? heights.at(-1);
    result.sort((a,b)=>Number(b.cinemana.height===chosen)-Number(a.cinemana.height===chosen));
  }
  return result; // Preference changes order, never hides any quality.
}

Object.assign(exports,{PREFIX,encodeId,decodeId,text,array,localized,mediaType,httpUrl,personDetail,isoDate,preview,meta,subtitles,streams});
};
factories['pager'] = exports => {

const { AddonError, assert }=require('errors');
const { preview }=require('mapping');
class Pager {
  constructor(config, log=()=>{}) { this.config=config;this.log=log;this.cursors=new Map(); }
  async page(key,skip,type,opts,load,{finite=false,all=false}={}) {
    assert(Number.isSafeInteger(skip)&&skip>=0,'OFFSET','Invalid skip');
    const now=Date.now();
    for(const [id,c] of this.cursors) if(c.expiry<now&&!c.busy) this.cursors.delete(id);
    let cursor=this.cursors.get(key);
    if(!cursor||skip<cursor.base) {
      cursor={page:0,base:0,rows:[],seen:new Set(),fingerprints:new Set(),ended:false,tail:Promise.resolve(),expiry:now+this.config.catalogTtl,busy:0};
      this.cursors.set(key,cursor);
    }
    while(this.cursors.size>64) {
      const oldest=[...this.cursors].find(([id,c])=>id!==key&&!c.busy);
      if(!oldest) break;this.cursors.delete(oldest[0]);
    }
    cursor.busy++;
    const job=cursor.tail.catch(()=>{}).then(async()=>{
      // A queued forward request may discard rows before this request starts.
      if(skip<cursor.base) return this.page(key,skip,type,opts,load,{finite,all});
      let requests=0;
      while(!cursor.ended&&(all || cursor.base+cursor.rows.length<skip+100)) {
        if(requests++>=this.config.pagesPerRequest) throw new AddonError('PAGE_BUDGET','Pagination still has more pages. Retry the same request to continue; no truncated success was returned.',503,{retryable:true,nextPage:cursor.page});
        const frame=await load(cursor.page);
        const raw=Array.isArray(frame)?frame:frame?.raw;
        const output=Array.isArray(frame)?frame:frame?.rows;
        assert(Array.isArray(raw)&&Array.isArray(output),'UPSTREAM_SHAPE','Catalog response must be an array',502);
        if(!raw.length){cursor.ended=true;break;}
        const fingerprint=createHash('sha256').update(JSON.stringify(raw)).digest('hex');
        assert(!cursor.fingerprints.has(fingerprint),'REPEATED_PAGE','Cinemana repeated a previous page; refusing false end-of-results',502);
        cursor.fingerprints.add(fingerprint);
        for(const row of output) {
          const item=preview(row,opts);
          if(!item){this.log({event:'invalid_catalog_row',nativeId:String(row?.nb||''),kind:String(row?.kind||'')});continue;}
          if((type!=='mixed'&&item.type!==type)||cursor.seen.has(item.id)) continue;
          cursor.seen.add(item.id);cursor.rows.push(item);
        }
        cursor.page++;
        if(finite) cursor.ended=true;
        // Native search/group pages may be smaller than 100. Only an EMPTY native
        // page proves the end. Filtering, dedupe, and mixed kinds never end the scan.
      }
      const start=skip-cursor.base;
      const metas=cursor.rows.slice(start,all?undefined:start+100);
      const discard=all?0:Math.min(cursor.rows.length,Math.max(0,skip-cursor.base-200));
      if(discard){cursor.rows.splice(0,discard);cursor.base+=discard;}
      cursor.expiry=Date.now()+this.config.catalogTtl;
      this.log({event:'catalog_page',returned:metas.length,skip,nativeNextPage:cursor.page,ended:cursor.ended,type});
      return metas;
    }).finally(()=>cursor.busy--);
    cursor.tail=job;return job;
  }
}

Object.assign(exports,{Pager});
};
factories['discovery'] = exports => {



const { assert }=require('errors');
const { array, localized, text }=require('mapping');
const { AsyncCache }=require('cache');
const TYPES = ['movie','series'];
const SORTS = {
  'الإضافة: الأحدث':'desc','الإضافة: الأقدم':'asc',
  'الإصدار: الأحدث':'r_desc','الإصدار: الأقدم':'r_asc',
  'الاسم الإنجليزي: أ–ي':'en_title_asc','الاسم الإنجليزي: ي–أ':'en_title_desc',
  'الاسم العربي: أ–ي':'ar_title_asc','الاسم العربي: ي–أ':'ar_title_desc',
  'المشاهدات: الأعلى':'views_desc','المشاهدات: الأقل':'views_asc',
  'تقييم المستخدمين: الأعلى':'rating_desc','تقييم المستخدمين: الأقل':'rating_asc',
  'IMDb: الأعلى':'stars_desc','IMDb: الأقل':'stars_asc',
};
const validRef = value => Boolean(text(value)) && text(value)!=='null' && text(value).length<=200;
const slug = value => /^[A-Za-z0-9_-]+$/.test(text(value))?text(value):'b64-'+Buffer.from(text(value)).toString('base64url');
const valid=validRef;
async function mapLimit(items, count, operation) {
  const results=new Array(items.length); let next=0;
  await Promise.all(Array.from({length:Math.min(count,items.length)},async()=>{
    while(next<items.length){const index=next++;results[index]=await operation(items[index],index);}
  }));return results;
}
function catalogDefinitions(index, opts, {includeLanguageVariants=false}={}) {
  const descriptors=[];
  const add=(source,id,label,extra={})=> { for(const type of TYPES) descriptors.push({source,id:`${id}-${type}`,type,name:`سينمانا • ${label} • ${opts.language==='ar'?(type==='movie'?'أفلام':'مسلسلات'):type}`, ...extra}); };
  add('all','cinemana-all',opts.language==='ar'?'كل الأعمال':'All titles');
  add('search','cinemana-search',opts.language==='ar'?'البحث الشامل':'Full search');
  add('banner','cinemana-banner',opts.language==='ar'?'العروض الرئيسية':'Featured');
  add('newly','cinemana-new',opts.language==='ar'?'المضاف حديثًا':'Recently added');
  for(const category of index.categories) {
    if(!valid(category.nb)) continue;
    const name=localized(category,'title',opts.language) || `Category ${category.nb}`;
    add('category',`cinemana-category-${slug(category.nb)}`,name,{category:text(category.nb)});
    // Language variants share the native category. Advertise the unfiltered
    // category once; retain the old routes only for installed clients/bookmarks.
    for(const lang of includeLanguageVariants?array(category.langArray):[]) if(valid(lang.langNb)) {
      add('category',`cinemana-category-${slug(category.nb)}-language-${slug(lang.langNb)}`,`${name} • ${text(lang[opts.language==='ar'?'lang_ar_title':'lang_en_title']) || lang.langNb}`,{category:text(category.nb),lang:text(lang.langNb)});
    }
  }
  for(const group of index.groups) {
    assert(valid(group.groupsID),'UPSTREAM_SHAPE','Home group has no valid groupsID',502);
    add('group',`cinemana-group-${slug(group.groupsID)}`,text(group.title) || `Group ${group.groupsID}`,{nativeId:text(group.groupsID),hasPagination:Number(group.hasPagination)!==0,content:array(group.content)});
  }
  for(const collection of index.collections) {
    assert(valid(collection.id),'UPSTREAM_SHAPE','Collection has no valid id',502);
    const title=text(collection.display_name) || text(collection.title) || `Collection ${collection.id}`;
    add('collection',`cinemana-collection-${slug(collection.id)}`,title,{nativeId:text(collection.id)});
    for(const [position,child] of array(index.collectionItems[text(collection.id)]).entries()) {
      const identity=valid(child.groupsID)?text(child.groupsID):`position-${position}`;
      add('collection-group',`cinemana-collection-${slug(collection.id)}-group-${slug(identity)}`,`${title} • ${text(child.display_name)||text(child.title)||identity}`,
        {nativeId:text(collection.id),groupId:valid(child.groupsID)?text(child.groupsID):undefined,position,content:array(child.content)});
    }
  }
  const unique=new Map();
  for(const descriptor of descriptors) {
    const key=`${descriptor.type}/${descriptor.id}`;
    const existing=unique.get(key);
    if(existing) { existing.content=[...array(existing.content),...array(descriptor.content)]; continue; }
    unique.set(key,descriptor);
  }
  return [...unique.values()];
}
class Discovery {
  constructor(api, config, log=()=>{}) { this.api=api;this.config=config;this.cache=new AsyncCache(16);this.log=log;this.status={ready:false}; }
  async getCategories() {
    return this.cache.get('native-categories', this.config.catalogTtl, async()=>{
      const rows=await this.api.categories();
      assert(Array.isArray(rows),'UPSTREAM_SHAPE','Invalid Cinemana categories',502);
      return rows;
    });
  }
  async get(opts) {
    const key=`${opts.language}-${opts.level}-${this.config.authorization?createHash('sha256').update(this.config.authorization).digest('hex').slice(0,16):'guest'}`;
    return this.cache.get(key,this.config.catalogTtl,async()=>{
      // Fresh disk cache avoids rediscovering every collection after each process restart.
      try {
        const cached=JSON.parse(await readFile(join(this.config.dataDir,`discovery-${key}.json`),'utf8'));
        const age=Date.now()-Date.parse(cached.observedAt);
        if(age>=0&&age<this.config.catalogTtl&&cached.language===opts.language&&cached.level===opts.level&&Array.isArray(cached.categories)&&Array.isArray(cached.groups)&&Array.isArray(cached.collections)) {
          catalogDefinitions(cached,opts);this.status={ready:true,source:'disk-fresh',observedAt:cached.observedAt};return {...cached,source:'disk-fresh'};
        }
      } catch {}

      try {
        const [categories,home,collections]=await Promise.all([this.getCategories(),this.api.home(opts.language,opts.level),this.api.collections(opts.level)]);
        assert(Array.isArray(categories)&&home&&Array.isArray(home.groups)&&Array.isArray(collections),'UPSTREAM_SHAPE','Invalid catalog discovery response',502);
        const entries=await mapLimit(collections,3,async collection=>{
          assert(valid(collection.id),'UPSTREAM_SHAPE','Invalid collection id',502);
          const rows=await this.api.collection(collection.id,opts.level);
          assert(Array.isArray(rows),'UPSTREAM_SHAPE','Invalid collection groups',502);
          return [text(collection.id),rows];
        });
        const index={categories,groups:home.groups,collections,collectionItems:Object.fromEntries(entries),observedAt:new Date().toISOString(),source:'live',language:opts.language,level:opts.level};
        catalogDefinitions(index,opts); // Validate before declaring discovery complete.
        await mkdir(this.config.dataDir,{recursive:true});
        const file=join(this.config.dataDir,`discovery-${key}.json`);
        await writeFile(file+'.tmp',JSON.stringify(index));await rename(file+'.tmp',file);
        this.status={ready:true,observedAt:index.observedAt,source:'live',categories:categories.length,groups:home.groups.length,collections:collections.length};
        return index;
      } catch(error) {
        this.status={ready:false,code:error.code||'DISCOVERY'};
        // A previously observed index preserves every declared catalog during an outage.
        // Its age/source is surfaced; failures never become a fabricated empty index.
        try {
          const cached=JSON.parse(await readFile(join(this.config.dataDir,`discovery-${key}.json`),'utf8'));
          assert(cached.language===opts.language&&cached.level===opts.level&&Array.isArray(cached.categories)&&Array.isArray(cached.groups)&&Array.isArray(cached.collections),'CACHE','Invalid discovery cache',502);
          catalogDefinitions(cached,opts);this.status={ready:true,source:'disk-stale',observedAt:cached.observedAt,upstreamError:error.code||'DISCOVERY'};
          return {...cached,source:'disk-stale'};
        } catch { throw error; }
      }
    });
  }
}

Object.assign(exports,{TYPES,SORTS,validRef,slug,mapLimit,catalogDefinitions,Discovery});
};
factories['manifest'] = exports => {
const { catalogDefinitions, TYPES, SORTS, validRef }=require('discovery');
const { PREFIX, array, text, localized }=require('mapping');
const extra = (name, values, isRequired=false) => ({name,isRequired,...(values?{options:values,optionsLimit:1}:{})});
function buildManifest(index, opts, baseUrl, bootstrap=false) {
  const categories=index.categories.filter(c=>validRef(c.nb)).map(c=>`${localized(c,'title',opts.language) || 'Category'} [${c.nb}]`);
  const languages=[...new Set(index.categories.flatMap(c=>array(c.langArray).filter(l=>validRef(l.langNb)).map(l=>`${text(l[opts.language==='ar'?'lang_ar_title':'lang_en_title'])||'Language'} [${l.langNb}]`)))];
  const descriptors=catalogDefinitions(index,opts);
  const legacyCount=catalogDefinitions(index,opts,{includeLanguageVariants:true}).length;
  return {
    id:'org.alwan.cinemana',version:'0.1.1',name:'سينمانا • Cinemana',
    description:bootstrap?'Bootstrap descriptor only. Install the running service /manifest.json to discover all live Cinemana sections.':'كتالوجات سينمانا الأصلية، البحث الكامل، التفاصيل، الجودات وجميع نسخ الترجمة. يحتاج اتصال الخدمة بشبكة تسمح بالوصول إلى سينمانا.',
    logo:`${baseUrl}/logo.png`,types:TYPES,idPrefixes:[PREFIX],
    resources:['catalog',...['meta','stream','subtitles','related'].map(name=>({name,types:TYPES,idPrefixes:[PREFIX]})),
      {name:'person',types:['person'],idPrefixes:[PREFIX]}],
    catalogs:descriptors.map(descriptor=>{
      const supportsFilters=['all','search','category'].includes(descriptor.source);
      const scopedLanguages=descriptor.category?index.categories.filter(c=>text(c.nb)===descriptor.category).flatMap(c=>array(c.langArray)):[];
      const languageGenres=[...new Set(scopedLanguages.filter(l=>validRef(l.langNb)).map(l=>`${text(l[opts.language==='ar'?'lang_ar_title':'lang_en_title'])||'Language'} [lang:${l.langNb}]`))];
      const languageChoices=descriptor.category?[...new Set(scopedLanguages.filter(l=>validRef(l.langNb)).map(l=>`${text(l[opts.language==='ar'?'lang_ar_title':'lang_en_title'])||'Language'} [${l.langNb}]`))]:languages;
      return {id:descriptor.id,type:descriptor.type,name:descriptor.name,extra:[...(descriptor.source==='search'?[]:[extra('skip')]),
        ...(descriptor.source==='search'?[extra('search',undefined,true)]:[]),
        ...(supportsFilters?[extra('genre',descriptor.category?languageGenres:categories),extra('language',languageChoices),extra('year'),extra('rating',Array.from({length:10},(_,i)=>String(i))),extra('staff')]:[]),
        ...(descriptor.source!=='search'&&supportsFilters?[extra('sort',Object.keys(SORTS))]:[]),
      ]};
    }),
    behaviorHints:{configurable:true,configurationRequired:false,p2p:false},
    config:[{key:'language',type:'select',title:'لغة المعلومات',options:['ar','en'],default:opts.language},
      {key:'subtitleMode',type:'select',title:'تسمية الترجمات: labels لـ Nuvio أو iso للعملاء القياسيين',options:['labels','iso'],default:opts.subtitleMode},
      {key:'quality',type:'select',title:'الجودة المفضلة أولًا، دون إخفاء بقية الجودات',options:['all','144','240','360','480','720','1080','2160'],default:opts.quality}],
    cinemana:{catalogLayout:'category-with-language-filter',catalogCount:descriptors.length,mergedLanguageCatalogs:legacyCount-descriptors.length,discoveryComplete:!bootstrap,discoverySource:index.source,observedAt:index.observedAt,categories:index.categories.length,groups:index.groups.length,collections:index.collections.length},
  };
}

Object.assign(exports,{buildManifest});
};
factories['home'] = exports => {
const { assert }=require('errors');
const { slug, validRef }=require('discovery');
const { array, httpUrl, preview, text }=require('mapping');

const HOME_GROUP_PREFIX = 'cinemana-home-group-';
const HOME_RECENT_ID = 'cinemana-home-recent';
const HOME_TTL_MS = 4 * 60 * 1000;

function previews(rows, opts) {
  const seen = new Set();
  return array(rows).flatMap(row => {
    const item = preview(row, opts);
    if (!item || seen.has(item.id)) return [];
    seen.add(item.id);
    return [item];
  });
}

class CinemanaHome {
  constructor(api, cache, pager) {
    this.api = api;
    this.cache = cache;
    this.pager = pager;
  }

  async groups(opts) {
    return this.cache.get(`home-groups:${opts.language}:${opts.level}`, HOME_TTL_MS, async () => {
      const home = await this.api.home(opts.language, opts.level);
      assert(Array.isArray(home?.groups), 'UPSTREAM_SHAPE', 'Invalid Cinemana home groups', 502);
      const groups = new Map();
      for (const group of home.groups) {
        const nativeId = text(group?.groupsID);
        const name = text(group?.title);
        if (!validRef(nativeId) || !name || groups.has(nativeId)) continue;
        groups.set(nativeId, {
          id: HOME_GROUP_PREFIX + slug(nativeId),
          nativeId,
          name,
          paginated: Number(group.hasPagination) === 1,
          rows: array(group.content),
        });
      }
      return [...groups.values()];
    });
  }

  async recent(opts) {
    return this.cache.get(`home-recent:${opts.level}`, HOME_TTL_MS, async () => {
      const rows = await this.api.newly(opts.level);
      assert(Array.isArray(rows), 'UPSTREAM_SHAPE', 'Invalid Cinemana recent titles', 502);
      return rows;
    });
  }

  async featured(opts) {
    return this.cache.get(`home-featured:${opts.language}:${opts.level}`, HOME_TTL_MS, async () => {
      const rows = await this.api.banner(opts.level);
      assert(Array.isArray(rows), 'UPSTREAM_SHAPE', 'Invalid Cinemana banners', 502);
      const seen = new Set();
      return rows.flatMap(row => {
        // The banner feed supplies cover art in imgObjUrl. Its medium thumb is a portrait poster.
        const banner = httpUrl(row?.imgObjUrl) || httpUrl(row?.imgThumbObjUrl) || httpUrl(row?.imgThumb);
        const item = preview(row, opts);
        if (!banner || !item || seen.has(item.id)) return [];
        seen.add(item.id);
        return [{ ...item, banner }];
      }).slice(0, 10);
    });
  }

  async load(opts) {
    const results = await Promise.allSettled([this.featured(opts), this.groups(opts), this.recent(opts)]);
    if (results.every(result => result.status === 'rejected')) throw results[0].reason;
    const [hero, groups, recent] = results.map(result => result.status === 'fulfilled' ? result.value : null);
    const shelves = groups?.map(({ id, name, paginated, rows }) => ({
      id, name, paginated, metas: previews(rows, opts),
    }));
    const latest = recent === null ? undefined : {
      id: HOME_RECENT_ID,
      name: opts.language === 'ar' ? 'أضيف مؤخراً' : 'Recently added',
      paginated: false,
      metas: previews(recent, opts),
    };
    return { hero: hero ?? undefined, groups: shelves, recent: latest };
  }

  async catalog(id, skip, opts) {
    if (id === HOME_RECENT_ID) {
      return { metas: skip === 0 ? previews(await this.recent(opts), opts) : [] };
    }
    const group = (await this.groups(opts)).find(group => group.id === id);
    assert(group, 'CATALOG', 'Unknown Cinemana home group', 404);
    if (!group.paginated) return { metas: skip === 0 ? previews(group.rows, opts) : [] };
    const key = JSON.stringify([group.id, opts.language, opts.level]);
    const metas = await this.pager.page(key, skip, 'mixed', opts, page => this.api.group(group.nativeId, opts.level, page));
    return { metas };
  }
}

Object.assign(exports,{HOME_GROUP_PREFIX,HOME_RECENT_ID,CinemanaHome});
};
factories['addon'] = exports => {

const { assert }=require('errors');
const { Discovery, catalogDefinitions, SORTS, mapLimit, validRef, slug, TYPES }=require('discovery');
const { Pager }=require('pager');
const { AsyncCache }=require('cache');
const { buildManifest }=require('manifest');
const { CinemanaHome, HOME_GROUP_PREFIX, HOME_RECENT_ID }=require('home');
const { decodeId, encodeId, PREFIX, text, array, httpUrl, localized, mediaType, meta, personDetail, preview, streams, subtitles }=require('mapping');

const nativeSortValues = new Set(Object.values(SORTS));
const categoryArtwork = (...urls) => urls.map(httpUrl).find(url => url && !/\/loadingImages\//i.test(url));

class CinemanaAddon {
  constructor(api, config, {log=()=>{}}={}) {
    this.api=api;this.config=config;this.discovery=new Discovery(api,config,log);this.pager=new Pager(config,log);this.cache=new AsyncCache(256);
    this.home=new CinemanaHome(api,this.cache,this.pager);
  }
  async manifest(opts,baseUrl) { return buildManifest(await this.discovery.get(opts),opts,baseUrl); }
  async categories(opts) {
    const rows = await this.discovery.getCategories();
    const categories = new Map();
    for (const row of rows) {
      if (!validRef(row?.nb)) continue;
      const id = text(row.nb);
      if (categories.has(id)) continue;
      const languages = new Map();
      for (const lang of array(row.langArray)) {
        if (!validRef(lang?.langNb)) continue;
        const key = text(lang.langNb);
        const name = text(opts.language === 'ar' ? lang.lang_ar_title : lang.lang_en_title) ||
          text(lang.lang_en_title) || text(lang.lang_ar_title) || key;
        languages.set(key, { id: key, name });
      }
      const position = Number(row.porder);
      const order = id === '0' ? Number.MAX_SAFE_INTEGER : (position > 0 ? position : Number.MAX_SAFE_INTEGER - 1);
      const catalog = `cinemana-category-${slug(id)}`;
      categories.set(id, {
        id, order, name: localized(row, 'title', opts.language) || id,
        description: text(row.description) || undefined,
        image: categoryArtwork(row.imgMediumThumbObjUrl, row.imgObjUrl, row.imgThumbObjUrl),
        languages: [...languages.values()],
        movieCatalogId: `${catalog}-movie`, seriesCatalogId: `${catalog}-series`,
      });
    }
    return { categories: [...categories.values()].sort((a, b) => a.order - b.order).map(({order, ...category}) => category) };
  }
  async categoryCover(id, opts) {
    const { categories } = await this.categories(opts);
    const category = categories.find(row => row.id === id);
    assert(category, 'CATALOG', 'Unknown Cinemana category', 404);
    if (category.image) return { image: category.image };
    return this.cache.get(`category-cover:${opts.level}:${id}`, 600000, async () => {
      for (const type of TYPES) {
        const rows = await this.api.catalog({type, category:id, level:opts.level, page:0});
        assert(Array.isArray(rows), 'UPSTREAM_SHAPE', 'Invalid native catalog', 502);
        for (const row of rows) {
          const image = categoryArtwork(row.imgObjUrl, row.imgMediumThumbObjUrl, row.imgThumbObjUrl);
          if (image) return { image };
        }
      }
      return {};
    });
  }
  async detail(id) {
    return this.cache.get(`detail:${id}`,60000,()=>this.freshDetail(id));
  }
  async freshDetail(id) {
    const row=await this.api.details(id);
    assert(row&&typeof row==='object'&&!Array.isArray(row)&&text(row.nb)===id,'IDENTITY','Cinemana detail identity mismatch',502);
    return row;
  }
  async handle(resource,type,id,extras,opts) {
    if (resource === 'person' && type === 'person') {
      const native = decodeId(id);
      return this.cache.get(`person:${opts.language}:${opts.level}:${native}`, 300000,
        async () => personDetail(native, await this.api.staff(native, opts.level), opts));
    }
    if(resource==='catalog'&&type==='mixed') {
      assert(id===HOME_RECENT_ID||id.startsWith(HOME_GROUP_PREFIX),'CATALOG','Unknown Cinemana home catalog',404);
      assert(Object.keys(extras).every(key=>key==='skip') && (extras.skip===undefined||/^\d+$/.test(extras.skip)),
        'OFFSET','Invalid home catalog offset');
      const skip=Number(extras.skip||0);
      assert(Number.isSafeInteger(skip),'OFFSET','Invalid home catalog offset');
      return this.home.catalog(id,skip,opts);
    }
    assert(['movie','series'].includes(type),'TYPE','Unsupported content type',404);
    if(resource==='catalog') return this.catalog(type,id,extras,opts);
    if(resource==='subtitles'&&!id.startsWith(PREFIX)) {
      if(text(extras.videoID).startsWith(PREFIX)) id=extras.videoID;
      else return {subtitles:[]}; // Never attach Cinemana subtitles to unrelated content.
    }
    const native=decodeId(id);
    if(resource==='qualities') {
      return {streams:streams(native, await this.api.transcodes(native), {}, {...opts,quality:'all'}, this.config)};
    }
    if(resource==='download-sources') {
      const [detail,rows]=await Promise.all([this.freshDetail(native),this.api.transcodes(native)]);
      assert(mediaType(detail)===type,'IDENTITY','Cinemana media type mismatch',502);
      assert(Array.isArray(rows),'UPSTREAM_SHAPE','Invalid quality list',502);
      return {streams:streams(native,rows,detail,{...opts,quality:'all'},this.config)};
    }
    if(resource==='related') {
      return this.cache.get(`related:${opts.language}:${native}`,300000,async()=>{
        const response=await this.api.recommendations(native);
        assert(text(response?.movieId)===native&&Array.isArray(response?.recommendations),'UPSTREAM_SHAPE','Invalid Cinemana recommendations',502);
        const seen=new Set([native]);
        const metas=[];
        for(const row of response.recommendations) {
          const candidate=text(row?.nb);
          if(!/^[1-9][0-9]*$/.test(candidate)||!mediaType(row)||seen.has(candidate)) continue;
          const item=preview(row,opts);
          if(!item) continue;
          seen.add(candidate);
          metas.push(item);
          if(metas.length===40) break;
        }
        return {metas};
      });
    }
    const detail=await this.detail(native);
    assert(mediaType(detail)===type,'IDENTITY','Cinemana media type mismatch',502);
    if (resource === 'season-details' && type === 'series') {
      const root = text(detail.rootSeries);
      const season = text(detail.season);
      assert(/^\d+$/.test(season) && Number.isSafeInteger(Number(season)), 'IDENTITY', 'Invalid Cinemana season', 502);
      return {meta:meta(detail, [], opts), season:Number(season), seriesId:encodeId(root && root !== '0' ? root : native)};
    }
    if(resource==='meta') {
      let rootDetail=detail;
      if(type==='series' && /^[1-9][0-9]*$/.test(text(detail.rootSeries)) && text(detail.rootSeries)!==native) {
        rootDetail=await this.detail(text(detail.rootSeries));
        assert(mediaType(rootDetail)==='series','IDENTITY','Series parent type mismatch',502);
      }
      const episodes=type==='series'?await this.api.episodes(text(rootDetail.nb)):[];
      assert(Array.isArray(episodes),'UPSTREAM_SHAPE','Invalid episode list',502);
      const result=meta(rootDetail,episodes,opts);
      if(rootDetail!==detail) {result.id=id;result.behaviorHints={defaultVideoId:encodeId(native)};result.cinemana.openedEpisodeNativeId=native;}
      return {meta:result};
    }
    if(resource==='stream') {
      const rows=await this.api.transcodes(native);assert(Array.isArray(rows),'UPSTREAM_SHAPE','Invalid quality list',502);
      return {streams:streams(native,rows,detail,opts,this.config)};
    }
    if(resource==='subtitles') return {subtitles:subtitles(detail,opts)};
    assert(false,'RESOURCE','Unsupported resource',404);
  }
  async catalog(type,id,extras,opts) {
    const known=['skip','search','genre','language','year','rating','sort','staff','nativeSearchPage'];
    assert(Object.keys(extras).every(key=>known.includes(key)),'FILTER','Unknown catalog filter');
    assert(extras.skip===undefined || /^\d+$/.test(extras.skip),'OFFSET','Invalid skip');
    const skip=Number(extras.skip||0);
    const searchCatalog=id===`cinemana-search-${type}`;
    const emptyIndex={categories:[],groups:[],collections:[],collectionItems:{}};
    // Text search needs neither home groups nor collection discovery.
    const index=searchCatalog || id.startsWith('cinemana-category-')
      ? {...emptyIndex,categories:!searchCatalog || extras.genre || extras.language ? await this.discovery.getCategories() : []}
      : await this.discovery.get(opts);
    const descriptor=catalogDefinitions(index,opts).find(d=>d.id===id&&d.type===type)
      || catalogDefinitions(index,opts,{includeLanguageVariants:true}).find(d=>d.id===id&&d.type===type);
    assert(descriptor,'CATALOG','Unknown Cinemana catalog',404);
    const query=text(extras.search),staff=text(extras.staff);
    assert(query.length<=160&&staff.length<=160,'SEARCH','Search too long');
    if(descriptor.source==='search'&&!query&&!staff) return {metas:[]};
    const filterable=['all','search','category'].includes(descriptor.source);
    assert(filterable || Object.keys(extras).every(k=>k==='skip'),'FILTER','This original curated catalog supports pagination, not advanced filters');
    const resolveChoice=(value,rows,idKey,label)=> {
      if(!value) return undefined;
      const suffix=/\[([^\]\r\n]{1,200})\]$/.exec(value)?.[1];
      const matches=rows.filter(row=>text(row[idKey])===value || text(row[idKey])===suffix || label(row)===value);
      const ids=[...new Set(matches.map(row=>text(row[idKey])))];
      assert(ids.length===1,'FILTER','Unknown or ambiguous native filter');return ids[0];
    };
    const genre=text(extras.genre);
    // In a fixed category, the standard genre control selects its language.
    // Native language IDs are explicitly tagged to avoid category-ID collisions.
    const genreLanguage=descriptor.category?/\[lang:([^\]\r\n]{1,200})\]$/.exec(genre)?.[1]:undefined;
    const categoryChoice=genreLanguage?undefined:resolveChoice(genre,index.categories,'nb',c=>localized(c,'title',opts.language));
    assert(!descriptor.category||!categoryChoice||descriptor.category===categoryChoice,'FILTER','Category does not match this section');
    const category=descriptor.category||categoryChoice;
    const languages=index.categories.filter(c=>!category||text(c.nb)===category).flatMap(c=>array(c.langArray));
    const languageLabel=l=>text(l[opts.language==='ar'?'lang_ar_title':'lang_en_title']);
    const genreLanguageChoice=resolveChoice(genreLanguage,languages,'langNb',languageLabel);
    const explicitLanguageChoice=resolveChoice(text(extras.language),languages,'langNb',languageLabel);
    assert(!genreLanguageChoice||!explicitLanguageChoice||genreLanguageChoice===explicitLanguageChoice,'FILTER','Conflicting language filters');
    const languageChoice=explicitLanguageChoice||genreLanguageChoice;
    assert(!descriptor.lang||!languageChoice||descriptor.lang===languageChoice,'FILTER','Language does not match this section');
    const lang=descriptor.lang||languageChoice;
    const year=text(extras.year);let first,last;
    if(year) {
      assert(/^\d{4}(?:,\d{4})?$/.test(year),'FILTER','year must be YYYY or YYYY,YYYY');
      [first,last]=year.split(',').map(Number);last??=first;assert(first<=last,'FILTER','Invalid year range');
    }
    const rating=text(extras.rating);assert(!rating||/^[0-9]$/.test(rating),'FILTER','Minimum IMDb rating must be 0–9');
    const sort=extras.sort?(nativeSortValues.has(extras.sort)?extras.sort:SORTS[extras.sort]):undefined;
    assert(!extras.sort||nativeSortValues.has(sort),'FILTER','Invalid native sort');
    assert(!((query||staff)&&sort),'FILTER','Native AdvancedSearch does not support sortParam; use sorting in a browse catalog');
    const request={type,category,lang,sort,query,staff,year:year?`${first},${last}`:undefined,rating:rating||undefined,level:opts.level};
    const key=JSON.stringify([descriptor.id,type,opts,request]);
    const isSearch=Boolean(query||staff);
    const nativePage=extras.nativeSearchPage;
    assert(nativePage===undefined || (searchCatalog && isSearch && /^\d+$/.test(nativePage) &&
      Number.isSafeInteger(Number(nativePage)) && extras.skip===undefined),'OFFSET','Invalid native search page');
    let finite=false,load;
    if(filterable) {
      load=async page=>{
        const rows=isSearch?await this.api.search({...request,page}):await this.api.catalog({...request,page});
        assert(Array.isArray(rows),'UPSTREAM_SHAPE','Invalid native catalog',502);
        // For filtering that the chosen native endpoint cannot express, inspect every
        // native row before paging the filtered output. No first-page-only filtering.
        const requiresLocalYear=!isSearch&&year;
        const requiresLocalRating=!isSearch&&Number(rating)>0;
        const requiresLocalLanguage=isSearch&&lang;
        if(!requiresLocalYear&&!requiresLocalRating&&!requiresLocalLanguage) return rows;
        const accepted=await mapLimit(rows,3,async row=>{
          let detail=row;
          if((requiresLocalYear&&!text(row.year))||(requiresLocalRating&&!text(row.stars))||(requiresLocalLanguage&&!row.videoLanguages)) detail=await this.detail(text(row.nb));
          if(requiresLocalYear&&!(Number(detail.year)>=first&&Number(detail.year)<=last)) return null;
          if(requiresLocalRating&&!(Number(detail.stars)>=Number(rating))) return null;
          if(requiresLocalLanguage) {
            const native=detail.videoLanguages;
            const labels=languages.filter(l=>text(l.langNb)===lang).flatMap(l=>[text(l.lang_ar_title),text(l.lang_en_title)]).filter(Boolean);
            if(!labels.some(label=>label===text(native?.ar_title)||label===text(native?.en_title))) return null;
          }
          return row;
        });
        // Pager receives raw page existence separately: an empty filtered page MUST
        // NOT signal source exhaustion. Preserve the raw page for end/repeat detection.
        return {raw:rows,rows:accepted.filter(Boolean)};
      };
    } else if(descriptor.source==='group') {
      finite=!descriptor.hasPagination;load=page=>finite?Promise.resolve(page===0?descriptor.content:[]):this.api.group(descriptor.nativeId,opts.level,page);
    } else if(descriptor.source==='collection-group') {
      finite=!descriptor.groupId;load=page=>finite?Promise.resolve(page===0?descriptor.content:[]):this.api.group(descriptor.groupId,opts.level,page);
    } else if(descriptor.source==='collection') {
      const children=array(index.collectionItems[descriptor.nativeId]);finite=!children.some(child=>validRef(child.groupsID));
      load=async page=>(await mapLimit(children,3,async child=>{
        if(validRef(child.groupsID)) return this.api.group(text(child.groupsID),opts.level,page);
        return page===0?array(child.content):[];
      })).flat();
    } else if(descriptor.source==='banner'||descriptor.source==='newly') {
      finite=true;load=async page=>{
        if(page!==0) return [];
        const result=descriptor.source==='banner'?await this.api.banner(opts.level):await this.api.newly(opts.level);
        assert(Array.isArray(result),'UPSTREAM_SHAPE','Invalid curated feed',502);return result;
      };
    }
    if(nativePage!==undefined) {
      // Stateless pages let Android render incrementally across independent JS workers.
      const frame=await load(Number(nativePage));
      const raw=Array.isArray(frame)?frame:frame.raw;
      const rows=Array.isArray(frame)?frame:frame.rows;
      const metas=rows.map(row=>preview(row,opts)).filter(item=>item?.type===type);
      const nativeSearchPageKey=raw.length
        ? createHash('sha256').update(JSON.stringify(raw.map(row=>text(row?.nb)).sort())).digest('hex')
        : undefined;
      return {metas,nativeSearchPageKey};
    }
    const metas=await this.pager.page(key,skip,type,opts,load,{finite,all:isSearch&&skip===0});
    return {metas};
  }
  async native(resource,id,opts) {
    if(resource==='index') return this.discovery.get(opts);
    if(resource==='details') return this.detail(decodeId(id));
    if(resource==='episodes') return this.api.episodes(decodeId(id));
    if(resource==='transcodes') return this.api.transcodes(decodeId(id));
    if(resource==='comments') return this.api.comments(decodeId(id));
    if(resource==='staff') return this.api.staff(decodeId(id),opts.level);
    assert(false,'RESOURCE','Unknown native extension',404);
  }
}

Object.assign(exports,{CinemanaAddon});
};
const config={authorization:'',mediaHeaders:{},dataDir:'discovery',catalogTtl:900000,pagesPerRequest:40};
const api=new (require('api').CinemanaApi)(config);const addon=new(require('addon').CinemanaAddon)(api,config);
function cinemaDownloadMetadata(encoded,type,encodedOptions) {
 const row=JSON.parse(encoded);const opts=JSON.parse(encodedOptions);
 const m=require('mapping');const id=require('api').nativeId(row.id);
 if(!Array.isArray(row.variants)|| (row.detail!=null&&
    (m.text(row.detail.nb)!==id||m.mediaType(row.detail)!==type)))throw Error('Invalid download metadata');
 return JSON.stringify({streams:m.streams(id,row.variants,row.detail||{},{...opts,quality:'all'},config)});
}
async function cinemaRequest(url){const base='https://cinemana.internal';if(!url.startsWith(base+'/'))throw Error('Foreign URL');const p=url.slice(base.length+1);const opts=typeof __cinema_options==='function'?JSON.parse(__cinema_options()):{language:'ar',level:'0',subtitleMode:'labels',quality:'all'};
if(p==='diagnostics.json')return JSON.stringify({version:'0.1.1',runtime:'embedded',sourcePagesStartAt:0,ready:true});
if(p==='manifest.json')return JSON.stringify(await addon.manifest(opts,base));
if(p==='native/home.json')return JSON.stringify(await addon.home.load(opts));
if(p==='native/categories.json')return JSON.stringify(await addon.categories(opts));
const categoryCover=/^native\/category-cover\/([^/]+)\.json$/.exec(p);
if(categoryCover)return JSON.stringify(await addon.categoryCover(decodeURIComponent(categoryCover[1]),opts));
const parts=p.replace(/\.json$/,'').split('/');if(parts.length<3||parts.length>4)throw Error('Invalid resource');const extras={};for(const pair of (parts[3]||'').split('&')){if(!pair)continue;const n=pair.indexOf('=');extras[decodeURIComponent(pair.slice(0,n))]=decodeURIComponent(pair.slice(n+1));}
return JSON.stringify(await addon.handle(parts[0],parts[1],decodeURIComponent(parts[2]),extras,opts));}
