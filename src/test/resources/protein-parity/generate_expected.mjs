// The style choices the REAL client offers (features/pdb/proteinStyleOptions.js). ProteinMcpToolsTest demands the MCP tools offer exactly these.
//   node generate_expected.mjs > expected.json
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const mod = await import(path.resolve(here, '../../../../../scisketch-client/src/features/pdb/proteinStyleOptions.js'));
const keys = (list) => list.map((o) => o.key);
process.stdout.write(JSON.stringify({
  structureStyles: keys(mod.STRUCTURE_STYLES),
  colorStyles: keys(mod.COLOR_STYLES),
  borderStyles: keys(mod.BORDER_STYLES),
  shadingStyles: keys(mod.SHADING_STYLES),
}, null, 1));
