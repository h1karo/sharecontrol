import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { readAdapters } from '../scripts/release/adapters.mjs';
import { prepareDownloadedArtifacts } from '../.github/scripts/release/publish.mjs';
import { gates, verifyQualification } from '../.github/scripts/release/qualification.mjs';

const [directory, commit, version, report] = process.argv.slice(2);
if (!directory || !/^[a-f0-9]{40}$/u.test(commit) || !version) {
    throw new Error('Usage: node qualification/report.mjs downloads commit version [report.json]');
}
const assets = await prepareDownloadedArtifacts(await readAdapters(), directory, version, { requireManifest: true });
const manifest = await readFile(join(directory, 'sharecontrol-release.json'), 'utf8');
const { artifacts } = JSON.parse(manifest);
if (report) {
    verifyQualification(await readFile(report, 'utf8'), commit, version, artifacts);
    console.log(`Matched ${commit} and ${assets.length} release assets`);
} else {
    const results = artifacts.map(({ file, sha256, testedEnvironments }) => ({
        file, sha256, testedEnvironments, failures: [], exclusions: [],
        gates: Object.fromEntries(gates.map(name => [name, { status: 'pending', evidence: '' }])),
    }));
    console.log(JSON.stringify({ commit, version, results }, null, 2));
}
