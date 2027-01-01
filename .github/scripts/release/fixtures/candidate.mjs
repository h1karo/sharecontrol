import { createHash } from 'node:crypto';

export const line = 'Configuration: current 1, supported 1';
export const commit = 'a'.repeat(40);
export const file = 'ShareControl-Paper26.3.jar';
export const jar = Buffer.from('sample');
export const version = '3.0.0';
export const identity = {
    repository: 'h1karo/sharecontrol', workflow: '.github/workflows/release.yml', workflowId: 7,
    runId: 456, attempt: 1, tag: 'v3.0.0-rc.1', tagObject: 'c'.repeat(40), commit,
};
export const environment = { minecraftVersion: '26.3', platform: { type: 'paper', version: '273' }, javaRuntime: '25.0.5.1+2-LTS' };
export const evidence = {
    source: identity,
    servers: [{
        minecraft: '26.3', id: 273, latest: true,
        sha256: '2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364',
    }],
    file, version, testedEnvironments: [environment], sha256: createHash('sha256').update(jar).digest('hex'),
};
export const artifact = { file, sha256: evidence.sha256, minimumJava: 25, testedEnvironments: [environment] };
export const manifest = Buffer.from(JSON.stringify({
    schemaVersion: 1, version, channel: 'stable', artifacts: [artifact],
}, null, 2) + '\n');
export const checks = [
    'installation', 'mining', 'structures', 'profiles', 'recovery', 'transfers', 'production',
    'locales', 'updates', 'lifecycle', 'performance',
];
export const result = {
    file, sha256: evidence.sha256, testedEnvironments: [environment], failures: [], exclusions: [],
    gates: Object.fromEntries(checks.map(name => [name, { status: 'pass', evidence: `run/${name}.log` }])),
};
export const report = { commit, version, results: [result] };
