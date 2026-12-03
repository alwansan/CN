import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { createContext, runInContext } from 'node:vm';
import { FakeApi, video } from '../../vendor/c2-cinemana/test/fixtures.js';

test('embedded C2 routes discovery, search and playback through the Android bridge', async () => {
  const bundle = await readFile(new URL('../../composeApp/src/androidMain/assets/cinemana/bundle.js', import.meta.url), 'utf8');
  const upstream = new FakeApi();
  const files = new Map();
  const calls = [];
  const context = createContext({
    __cinema_options: () => JSON.stringify({ language: 'ar', level: '0', subtitleMode: 'labels', quality: 'all' }),
    __cinema_hash: value => createHash('sha256').update(value).digest('hex'),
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
  await assert.rejects(context.cinemaRequest('https://example.org/manifest.json'), /Foreign URL/);
});
