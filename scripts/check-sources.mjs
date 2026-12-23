// Every source the comparison cites still answers. Only warns: sites move pages, and some turn away
// requests that don't come from a browser.
//
//   node scripts/check-sources.mjs
import {readFileSync} from 'node:fs';

const {sources, solutions} = JSON.parse(readFileSync(new URL('../site/compare.json', import.meta.url), 'utf8'));
const cited = new Set(solutions.flatMap(s => Object.values(s.values).flatMap(v => v.source || [])));
let gone = 0;
for (const [id, s] of Object.entries(sources)) {
  if (!cited.has(id)) console.log(`warning: ${id} is listed but nothing cites it`);
  let status;
  try {
    const r = await fetch(s.url, {redirect: 'follow', signal: AbortSignal.timeout(20000), headers: {'User-Agent': 'Mozilla/5.0 (link check)'}});
    status = r.status;
  } catch (e) {
    status = e.name;
  }
  const ok = status === 200;
  if (!ok) gone++;
  console.log(`${ok ? 'ok  ' : 'WARN'} ${status} ${id} ${s.url}`);
}
console.log(gone ? `${gone} sources didn't answer: check them by hand` : 'Every source answers');
