import { assert } from './errors.js';
import { slug, validRef } from './discovery.js';
import { array, httpUrl, preview, text } from './mapping.js';

export const HOME_GROUP_PREFIX = 'cinemana-home-group-';
export const HOME_RECENT_ID = 'cinemana-home-recent';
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

export class CinemanaHome {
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
