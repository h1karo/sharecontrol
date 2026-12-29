import { qualificationLine, verifyDownloads } from '../.github/scripts/release/candidate.mjs';
import { isDeepStrictEqual } from 'node:util';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { readAdapters } from '../scripts/release/adapters.mjs';
import { prepareDownloadedArtifacts } from '../.github/scripts/release/downloads.mjs';
import { gates, verifyQualification } from '../.github/scripts/release/qualification.mjs';

const [directory, commit, version, ...args] = process.argv.slice(2);
const hasSource = args[0] === '--source';
const report = args[hasSource ? 2 : 0];
if (!directory || !/^[a-f0-9]{40}$/u.test(commit) || !version || args.length > (hasSource ? 3 : 1) || (hasSource && !args[1])) {
    throw new Error('Usage: node qualification/report.mjs downloads commit version [--source source.json] [report.json]');
}
const source = hasSource ? JSON.parse(await readFile(args[1], 'utf8')) : undefined;
if (hasSource) await verifyDownloads(directory, source, commit, version);
const { assets, artifacts, missing } = await prepareDownloadedArtifacts(await readAdapters(), directory, version, { requireManifest: true });
for (const [name, bytes] of missing) {
    await writeFile(join(directory, name), bytes, { flag: 'wx' });
}
if (report) {
    const text = await readFile(report, 'utf8');
    verifyQualification(text, commit, version, artifacts);
    const accepted = JSON.parse(text);
    if (!isDeepStrictEqual(accepted.source, source)) throw new Error('Different candidate source');
    if (source) console.log(qualificationLine(accepted));
    console.log(`Matched ${commit} and ${assets.length} release assets`);
} else {
    const results = artifacts.map(({ file, sha256, testedEnvironments }) => ({
        file, sha256, testedEnvironments, failures: [], exclusions: [],
        gates: Object.fromEntries(gates.map(name => [name, { status: 'pending', evidence: '' }])),
    }));
    console.log(JSON.stringify({ commit, version, source, results }, null, 2));
}
