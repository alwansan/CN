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
      if (path === 'allVideoInfo/id/1') return JSON.stringify(await upstream.details('1'));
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
  assert.equal((await request('meta/movie/alwan.cinemana%3A1.json')).meta.id, 'alwan.cinemana:1');
  assert.equal((await request('stream/movie/alwan.cinemana%3A1.json')).streams[0].url, 'https://media.example/1.mp4');
  const related = await request('related/movie/alwan.cinemana%3A1.json');
  assert.deepEqual(related.metas.map(item => [item.id, item.type]), [
    ['alwan.cinemana:3', 'series'],
    ['alwan.cinemana:2', 'movie'],
  ]);
  await assert.rejects(context.cinemaRequest('https://example.org/manifest.json'), /Foreign URL/);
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
