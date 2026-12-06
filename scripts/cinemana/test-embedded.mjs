import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { createContext, runInContext } from 'node:vm';
import { FakeApi, video } from '../../vendor/c2-cinemana/test/fixtures.js';
import { subtitles as nativeSubtitles } from '../../vendor/c2-cinemana/src/mapping.js';

// The native bridge converts a C string; a literal NUL must never cross it.
function bridgeHash(value) {
  assert(!value.includes('\0'));
  return createHash('sha256').update(JSON.parse(value)).digest('hex');
}

test('embedded C2 routes discovery, search and playback through the Android bridge', async () => {
  const bundle = await readFile(new URL('../../composeApp/src/androidMain/assets/cinemana/bundle.js', import.meta.url), 'utf8');
  const upstream = new FakeApi();
  const files = new Map();
  const calls = [];
  const context = createContext({
    __cinema_options: () => JSON.stringify({ language: 'ar', level: '0', subtitleMode: 'labels', quality: 'all' }),
    __cinema_hash: bridgeHash,
    __cinema_recommend: async movieId => {
      assert.equal(movieId, 1);
      return JSON.stringify({
        movieId, recommendations: [video(1), video(3, '2'), video(3, '2'), video(2), {nb: 'x'}],
      });
    },
    __cinema_base64: value => Buffer.from(value).toString('base64url'),
    __cinema_file: (action, path, value) => {
      if (action === 'read') {
        if (!files.has(path)) throw Error('Cache miss');
        return files.get(path);
      }
      if (action === 'write') files.set(path, value);
      if (action === 'rename') {
        files.set(value, files.get(path));
        files.delete(path);
      }
      return '';
    },
    __cinema_get: async (path, encoded) => {
      const query = JSON.parse(encoded);
      calls.push({ path, query });
      if (path === 'categories') return JSON.stringify(await upstream.categories());
      if (path.startsWith('videoGroups/')) return JSON.stringify(await upstream.home());
      if (path.startsWith('collectionsId/')) return JSON.stringify(await upstream.collections());
      if (path.startsWith('getCollection/')) return JSON.stringify(await upstream.collection('99'));
      if (path === 'AdvancedSearch') return JSON.stringify(query.page === 0 ? [video(1)] : []);
      if (path === 'allVideoInfo/id/1') return JSON.stringify({
        ...await upstream.details('1'),
        actorsInfo: [{
          nb: '22', name: 'An Actor',
          staff_img: 'https://media.example/actor.jpg',
          staff_img_medium_thumb: 'https://media.example/actor-thumb.jpg',
        }],
      });
      if (path === 'staff/actorID/22/level/0') return JSON.stringify({
        title: 'An Actor', role: 'Actor', imgObjUrl: 'https://media.example/actor.jpg',
        items: [video(1), video(31, '2', {rootSeries: '30'}), video(32, '2', {rootSeries: '30'}), video(30, '2')],
      });
      if (path === 'transcoddedFiles/id/1') return JSON.stringify(await upstream.transcodes('1'));
      throw Error(`Unexpected fixture route ${path}`);
    },
  });
  runInContext(bundle, context);
  const request = async path => JSON.parse(await context.cinemaRequest(`https://cinemana.internal/${path}`));
  const manifest = await request('manifest.json');
  assert.equal(manifest.cinemana.discoveryComplete, true);
  assert(manifest.catalogs.some(item => item.id === 'cinemana-search-movie'));

  const search = await request('catalog/movie/cinemana-search-movie/search=Arabic%20title.json');
  assert.equal(search.metas[0].id, 'alwan.cinemana:1');
  assert.equal(calls.find(call => call.path === 'AdvancedSearch').query.videoTitle, 'Arabic title');
  const detail = (await request('meta/movie/alwan.cinemana%3A1.json')).meta;
  assert.equal(detail.id, 'alwan.cinemana:1');
  assert.deepEqual(detail.app_extras.cast, [{
    name: 'An Actor', cinemanaId: 'alwan.cinemana:22', photo: 'https://media.example/actor-thumb.jpg',
  }]);
  const actor = await request('person/person/alwan.cinemana%3A22.json');
  assert.equal(actor.person.name, 'An Actor');
  assert.equal(actor.person.originalPhoto, 'https://media.example/actor.jpg');
  assert.deepEqual(actor.metas.map(({type, id}) => [type, id]), [['movie','alwan.cinemana:1'], ['series','alwan.cinemana:30']]);
  await assert.rejects(request('person/person/tt22.json'), /Foreign media ID/);
  assert.equal((await request('stream/movie/alwan.cinemana%3A1.json')).streams[0].url, 'https://media.example/1.mp4');
  const requestsBeforeQuality = calls.length;
  const qualities = await request('qualities/movie/alwan.cinemana%3A1.json');
  assert(qualities.streams.length > 0);
  assert(qualities.streams.every(item => item.subtitles.length === 0));
  assert.deepEqual(calls.slice(requestsBeforeQuality).map(item => item.path), ['transcoddedFiles/id/1']);
  const checkedBefore = calls.length;
  const options = JSON.stringify({ language: 'ar', level: '0', subtitleMode: 'labels', quality: 'all' });
  const variants = await upstream.transcodes('1');
  const metadata = { id: '1', variants, detail: {
    ...await upstream.details('1'),
    translations: [{ id: 1, name: 'arabic', type: 'ar', extention: 'srt', file: 'https://media.example/1.srt' }],
  } };
  assert.deepEqual(JSON.parse(context.cinemaDownloadMetadata(JSON.stringify({ id: '1', variants }), 'movie', options)), qualities);
  const mapped = JSON.parse(context.cinemaDownloadMetadata(JSON.stringify(metadata), 'movie', options));
  assert(mapped.streams[0].subtitles.some(item => item.url.endsWith('.srt')));
  assert.throws(() => context.cinemaDownloadMetadata(JSON.stringify(metadata), 'series', options), /Invalid download metadata/);
  assert.equal(calls.length, checkedBefore);
  const previousSources = calls.length;
  const sources = await request('download-sources/movie/alwan.cinemana%3A1.json');
  assert.equal(sources.streams[0].url, 'https://media.example/1.mp4');
  assert.deepEqual(calls.slice(previousSources).map(({path}) => path).sort(), ['allVideoInfo/id/1', 'transcoddedFiles/id/1']);
  const related = await request('related/movie/alwan.cinemana%3A1.json');
  assert.deepEqual(related.metas.map(item => [item.id, item.type]), [
    ['alwan.cinemana:3', 'series'],
    ['alwan.cinemana:2', 'movie'],
  ]);
  await assert.rejects(context.cinemaRequest('https://example.org/manifest.json'), /Foreign URL/);
});

test('category browsing loads independently with official covers, languages and native sorting', async () => {
  const bundle = await readFile(new URL('../../composeApp/src/androidMain/assets/cinemana/bundle.js', import.meta.url), 'utf8');
  const thumbnail = 'https://media.example/category.jpg';
  const representative = 'https://media.example/movie.jpg';
  const rows = [
    { nb: '99', ar_title: 'Other', porder: '0', imgObjUrl: 'https://media.example/loadingImages/loading.gif' },
    { nb: '84', ar_title: 'Action', porder: '1', imgMediumThumbObjUrl: thumbnail, langArray: [
      { langNb: '7', lang_ar_title: 'Arabic' },
    ] },
    { nb: '0', ar_title: 'Unclassified', porder: '10000' },
  ];
  const requests = [];
  const context = createContext({
    __cinema_hash: bridgeHash,
    __cinema_base64: value => Buffer.from(value).toString('base64url'),
    __cinema_get: async (path, encoded) => {
      const query = JSON.parse(encoded);
      requests.push([path, query]);
      if (path === 'categories') return JSON.stringify(rows);
      assert.equal(path, 'video/V/2');
      return JSON.stringify(query.pageNumber === 0 ? [video(5, query.videoKind, {imgObjUrl: representative})] : []);
    },
  });
  runInContext(bundle, context);
  const get = async path => JSON.parse(await context.cinemaRequest(`https://cinemana.internal/${path}`));
  const { categories } = await get('native/categories.json');
  assert.deepEqual(categories.map(x => x.id), ['84', '99', '0']);
  assert.equal(categories[0].image, thumbnail);
  assert.deepEqual(categories[0].languages, [{id:'7',name:'Arabic'}]);
  assert.equal(categories[1].image, undefined);
  assert.deepEqual(await get('native/category-cover/99.json'), {image:representative});
  const contents = await get(`catalog/series/${categories[0].seriesCatalogId}/language=7&sort=stars_asc.json`);
  assert.equal(contents.metas[0].type, 'series');
  assert.equal(contents.metas[0].background, representative);
  assert.deepEqual(requests.filter(([,q]) => q.categoryNb === '84')[0][1], {
    categoryNb:'84',videoKind:'2',langNb:'7',sortParam:'stars_asc',itemsPerPage:30,pageNumber:0,level:'0',
  });
  assert.equal(requests.filter(([path]) => path === 'categories').length, 1);
  await assert.rejects(get(`catalog/movie/${categories[0].movieCatalogId}/sort=__proto__.json`), /Invalid native sort/);
});


test('embedded subtitle endpoints return signed ASS and native languages without Termux', async () => {
  const bundle = await readFile(new URL('../../composeApp/src/androidMain/assets/cinemana/bundle.js', import.meta.url), 'utf8');
  const track = (id, name, type, extention, file) => ({ id,name,type,extention,file });
  const root = 'https://subs.example/episode/';
  const records = {
    101909: video(101909, '1', { translations: [
      track(1,'arabic','ar','srt',root+'ar.srt'), track(2,'english','en','srt',root+'en.srt'),
      track(3,'arabic','ar','vtt',root+'ar.vtt'),
    ] }),
    3072530: video(3072530, '2', { spTranslationFile:'special.ass', translations: [
      track(4,'arabic','ar','srt',root+'ar.srt'),
      track(5,'special','sp','ass',root+'special.ass?signature=fixture'),
    ] }),
  };
  const calls = [];
  const context = createContext({
    __cinema_hash: bridgeHash,
    __cinema_get: async path => {
      calls.push(path);
      assert.match(path, /^allVideoInfo\/id\/\d+$/);
      return JSON.stringify(records[path.split('/').at(-1)]);
    },
  });
  runInContext(bundle, context);
  const request = async (type, id) => JSON.parse(await context.cinemaRequest(
    'https://cinemana.internal/subtitles/' + type + '/alwan.cinemana%3A' + id + '.json',
  )).subtitles;
  const movie = await request('movie',101909);
  assert.deepEqual(movie.map(sub => [sub.lang,sub.cinemana.extension]), [['ara','srt'],['eng','srt']]);
  const episode = await request('series',3072530);
  assert.deepEqual(episode.map(sub => [sub.label,sub.cinemana.extension]), [['arabic','srt'],['special','ass']]);
  assert.equal(episode[1].url,root+'special.ass?signature=fixture');
  const options = {language:'ar',subtitleMode:'labels',hideVtt:true};
  assert.deepEqual(movie.map(sub=>sub.id), nativeSubtitles(records[101909], options).map(sub=>sub.id));
  assert.deepEqual(episode.map(sub=>sub.id), nativeSubtitles(records[3072530], options).map(sub=>sub.id));
  assert.deepEqual(calls,['allVideoInfo/id/101909','allVideoInfo/id/3072530']);
});

test('embedded Cinemana Home uses native landscape banners and ordered mixed shelves', async () => {
  const bundle = await readFile(new URL('../../composeApp/src/androidMain/assets/cinemana/bundle.js', import.meta.url), 'utf8');
  const poster = 'https://media.example/11_poster.jpg';
  const cover = 'https://media.example/11_cover.jpg';
  const context = createContext({
    __cinema_hash: bridgeHash,
    __cinema_get: async (path, encoded) => {
      const query = JSON.parse(encoded);
      const mixed = [video(11), video(12, '2')];
      if (path === 'banner/level/0') return JSON.stringify([video(11, '1', {imgObjUrl:cover, imgMediumThumbObjUrl:poster})]);
      if (path === 'newlyVideosItems/level/0/offset/12/') return JSON.stringify(mixed);
      if (path === 'videoGroups/lang/ar/level/0') {
        return JSON.stringify({groups:[
          {groupsID:'51', title:'مختارات سينمانا', hasPagination:1, content:mixed},
          {groupsID:'50', title:'أعمال أخرى', hasPagination:0, content:[video(12, '2')]},
        ]});
      }
      if (path === 'videoListPagination') {
        assert.equal(query.groupID, '51');
        return JSON.stringify(query.page === 0 ? mixed : []);
      }
      throw Error(`Unexpected fixture route ${path}`);
    },
  });
  runInContext(bundle, context);
  const request = async path => JSON.parse(await context.cinemaRequest(`https://cinemana.internal/${path}`));
  const home = await request('native/home.json');
  assert.equal(home.hero[0].banner, cover);
  assert.equal(home.hero[0].poster, poster);
  assert.deepEqual(home.groups.map(group => group.name), ['مختارات سينمانا', 'أعمال أخرى']);
  assert.deepEqual(home.recent.metas.map(item => item.type), ['movie', 'series']);
  const opened = await request(`catalog/mixed/${home.groups[0].id}.json`);
  assert.deepEqual(opened.metas.map(item => item.id), home.groups[0].metas.map(item => item.id));
});
