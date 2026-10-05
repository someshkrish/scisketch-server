// Runs the REAL client geometry (PathGeometry.js) over cases.json. The Java port (PenPaths) must match this output --
// see PenPathsParityTest.   node generate_expected.mjs > expected.json
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const client = path.resolve(here, '../../../../../scisketch-client/src/utils/PathGeometry.js');
const { pathDataToSegmentGroups, segmentsToPathData } = await import(client);
const cases = JSON.parse(readFileSync(path.join(here, 'cases.json'), 'utf8'));
const out = cases.map((c) => ({
  name: c.name,
  d: c.d,
  groups: pathDataToSegmentGroups(c.d).map((g) => ({
    closed: g.closed,
    segments: g.segments,
    pathData: segmentsToPathData(g.segments, g.closed),
  })),
}));
process.stdout.write(JSON.stringify(out, null, 1));
