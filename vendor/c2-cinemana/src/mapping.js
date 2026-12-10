import { createHash } from 'node:crypto';
import { assert } from './errors.js';
import { nativeId } from './api.js';
export const PREFIX = 'alwan.cinemana:';
export const encodeId = id => PREFIX + nativeId(id);
export function decodeId(id) { assert(typeof id === 'string' && id.startsWith(PREFIX), 'IDENTITY', 'Foreign media ID', 404); return nativeId(id.slice(PREFIX.length)); }
export const text = value => value === undefined || value === null ? '' : String(value).trim();
export const array = value => Array.isArray(value) ? value : [];
export const localized = (row, key, language = 'ar') => text(row?.[`${language}_${key}`]) || text(row?.[`${language==='ar'?'en':'ar'}_${key}`]) || text(row?.[key]);
export const mediaType = row => text(row.kind) === '1' ? 'movie' : text(row.kind) === '2' ? 'series' : undefined;
export function httpUrl(value) {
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

export function personDetail(id, row, opts) {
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

export function isoDate(value) {
  const raw = text(value); if (!/^\d{4}-\d{2}-\d{2}(?:$|[ T])/.test(raw)) return undefined;
  let candidate = raw.replace(' ', 'T'); if (candidate.length === 10) candidate += 'T00:00:00Z';
  else if (!/(Z|[+-]\d{2}:?\d{2})$/.test(candidate)) candidate += 'Z';
  const date = new Date(candidate); return Number.isFinite(date.getTime()) ? date.toISOString() : undefined;
}
export function preview(row, opts) {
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
export function meta(row, episodes, opts) {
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
export function subtitles(row, opts) {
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
export function streams(id, rows, detail, opts, config) {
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
