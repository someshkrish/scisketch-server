// Runs the REAL client implementation over cases.json and prints what it produces. The Java port
// (GraphChartRequest) must match this output exactly -- see GraphChartRequestParityTest.
//   node generate_expected.mjs > expected.json
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const here = path.dirname(fileURLToPath(import.meta.url));
const client = path.resolve(here, '../../../../../scisketch-client/src/features/graph/utils/graphChartRequest.js');
const { buildChartRequestForGraph } = await import(client);
const cases = JSON.parse(readFileSync(path.join(here, 'cases.json'), 'utf8'));
const out = cases.map((c) => {
  const r = buildChartRequestForGraph(c.editContext, c.rows);
  // JSON round trip == what goes over the wire (drops undefined keys, NaN -> null)
  return { name: c.name, expected: r ? JSON.parse(JSON.stringify({ chartType: r.chartType, body: r.body })) : null };
});
process.stdout.write(JSON.stringify(out, null, 1));
