import { createHash } from 'node:crypto';
import { assert } from './errors.js';
import { Discovery, catalogDefinitions, SORTS, mapLimit, validRef, slug, TYPES } from './discovery.js';
import { Pager } from './pager.js';
import { AsyncCache } from './cache.js';
import { buildManifest } from './manifest.js';
import { CinemanaHome, HOME_GROUP_PREFIX, HOME_RECENT_ID } from './home.js';
import { decodeId, encodeId, PREFIX, text, array, httpUrl, localized, mediaType, meta, personDetail, preview, streams, subtitles } from './mapping.js';

const nativeSortValues = new Set(Object.values(SORTS));
const categoryArtwork = (...urls) => urls.map(httpUrl).find(url => url && !/\/loadingImages\//i.test(url));

export class CinemanaAddon {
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
