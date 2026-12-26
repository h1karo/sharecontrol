import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { publish } from './publish.mjs';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { verifyQualification, verifyConfiguration } from './qualification.mjs';

const line = 'Configuration: current 1, supported 1';
const commit = 'a'.repeat(40);
const file = 'ShareControl-Paper26.3.jar';
const jar = Buffer.from('sample');
const version = '1.2.3';
const environment = { minecraftVersion: '26.3', platform: { type: 'paper', version: '273' }, javaRuntime: '25.0.5.1+2-LTS' };
const evidence = {
    file, version, testedEnvironments: [environment], sha256: createHash('sha256').update(jar).digest('hex'),
};
const artifact = verifiedArtifact(version, { id: 'paper', jar: file, java: 25, versions: ['26.3'] }, evidence, jar);
const checks = [
    'installation', 'mining', 'structures', 'profiles', 'recovery', 'transfers', 'production',
    'locales', 'updates', 'lifecycle', 'performance',
];
const result = {
    file, sha256: evidence.sha256, testedEnvironments: [environment], failures: [], exclusions: [],
    gates: Object.fromEntries(checks.map(name => [name, { status: 'pass', evidence: `run/${name}.log` }])),
};
const report = { commit, version, results: [result] };

test('requires complete results for the tested commit, JAR and runtime', () => {
    const verify = input => verifyQualification(JSON.stringify(input), commit, version, [artifact]);
    verify(report);
    assert.throws(() => verify({ ...report, logs: 'é'.repeat(25000) }), /48 KiB/);
    for (const change of [
        { commit: 'b'.repeat(40) }, { version: '3.0.0' }, { results: [] }, { results: [result, result] },
    ]) assert.throws(() => verify({ ...report, ...change }));
    for (const change of [
        { file: 'other.jar' }, { sha256: '0'.repeat(64) }, { failures: ['lost profile'] }, { exclusions: null },
        { testedEnvironments: [{ ...environment, platform: { type: 'paper', version: '274' } }] },
        { testedEnvironments: [{ ...environment, javaRuntime: '26' }] },
    ]) assert.throws(() => verify({ ...report, results: [{ ...result, ...change }] }));
    for (const gate of checks) {
        for (const value of [undefined, { status: 'skip', evidence: 'log' }, { status: 'pass', evidence: ' ' }]) {
            const gates = { ...result.gates, [gate]: value };
            assert.throws(() => verify({ ...report, results: [{ ...result, gates }] }), new RegExp(gate));
        }
    }
});

test('rejects missing, contradictory and duplicate declarations', () => {
    for (const message of ['', line.replace('supported 1', 'supported 2'), line + '\n' + line,
        line + '\n Configuration: current 2, supported 1–2']) {
        assert.throws(() => verifyConfiguration(message), /Configuration/);
    }
});

test('rehearses the publisher on downloaded bytes and retries without duplicating notes', async t => {
    const directory = await mkdtemp(join(tmpdir(), 'qualification-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    await writeFile(join(directory, file), jar);
    await writeFile(join(directory, file + '.evidence.json'), JSON.stringify(evidence));
    await writeFile(join(directory, file + '.manifest.json'), prepareManifest(version, [artifact]));
    let qualification = report;
    let annotation = line;
    if (process.env.REHEARSE_DIRECTORY) {
        const source = process.env.REHEARSE_DIRECTORY;
        qualification = JSON.parse(await readFile(join(source, 'qualification.json'), 'utf8'));
        annotation = await readFile(join(source, 'annotation.txt'), 'utf8');
        assert.equal(qualification.version, '3.0.0');
        const head = execFileSync('git', ['rev-parse', 'HEAD'], { encoding: 'utf8' }).trim();
        assert.equal(qualification.commit, head, 'Check out the exact candidate before rehearsal');
        for (const name of [file, file + '.evidence.json', file + '.manifest.json']) {
            await writeFile(join(directory, name), await readFile(join(source, name)));
        }
    }
    const tag = 'v' + qualification.version;
    const previous = { ...process.env };
    t.after(() => {
        for (const key of ['TAG', 'TESTED_COMMIT', 'RELEASE_VERSION', 'SHARECONTROL_QUALIFICATION']) {
            if (previous[key] === undefined) delete process.env[key];
            else process.env[key] = previous[key];
        }
    });
    Object.assign(process.env, { TESTED_COMMIT: qualification.commit, TAG: tag, RELEASE_VERSION: qualification.version });
    delete process.env.SHARECONTROL_QUALIFICATION;
    const releases = [];
    const assets = [];
    let message = annotation;
    const repos = {
        listReleases() {}, listReleaseAssets() {},
        async createRelease(params) {
            assert.equal(params.generate_release_notes, true);
            const data = { ...params, id: 1, body: params.body + '\n\nGenerated notes' };
            releases.push(data);
            return { data };
        },
        async getRelease() { return { data: releases[0] }; },
        async uploadReleaseAsset({ name, data }) {
            assets.push({ name, state: 'uploaded', size: data.length, digest: 'sha256:' + createHash('sha256').update(data).digest('hex') });
        },
        async updateRelease({ draft }) {
            releases[0].draft = draft;
            return { data: releases[0] };
        },
    };
    const git = {
        getRef: async () => ({ data: { object: { type: 'tag', sha: 'abc' } } }),
        getTag: async () => ({ data: { tag, message, object: { type: 'commit', sha: qualification.commit } } }),
    };
    const github = {
        rest: { git, repos },
        paginate: async method => method === repos.listReleases ? releases : assets,
        graphql: async () => ({ repository: { releases: { nodes: [], pageInfo: {} } } }),
    };
    const run = () => publish({ github, context: { repo: { owner: 'owner', repo: 'repo' }, serverUrl: 'https://github.com', runId: 1 }, directory });
    await assert.rejects(run(), /Missing gameplay/);
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify({ ...qualification, results: [{ ...qualification.results[0], sha256: '0'.repeat(64) }] });
    await assert.rejects(run(), /verified bytes/);
    for (const change of [
        environment => { environment.platform.version += '0'; },
        environment => { environment.javaRuntime += '.1'; },
        environment => { environment.minecraftVersion = 'unsupported'; },
    ]) {
        const changed = structuredClone(qualification);
        change(changed.results[0].testedEnvironments[0]);
        process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(changed);
        await assert.rejects(run(), /verified bytes/);
        assert.equal(releases.length, 0);
    }
    const incomplete = structuredClone(qualification);
    incomplete.results[0].gates.structures.status = 'pending';
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(incomplete);
    await assert.rejects(run(), /structures/);
    assert.equal(releases.length, 0);
    if (process.env.REHEARSE_DIRECTORY && process.env.SIMULATE_STRUCTURES === '1') {
        // Retain the genuine pending report on disk. Only the fake repository
        // receives the simulated result for the subsequent retry assertions.
        assert.equal(qualification.results[0].gates.structures.status, 'pending');
        process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(qualification);
        await assert.rejects(run(), /structures/);
        assert.equal(releases.length, 0);
        console.log('Pending structures rejected before draft. Simulating this gate in memory for publisher tests only.');
        qualification.results[0].gates.structures = { status: 'pass', evidence: 'Synthetic publisher test only' };
    }
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(qualification);
    const annotatedRef = git.getRef;
    git.getRef = async () => ({ data: { object: { type: 'commit', sha: qualification.commit } } });
    await assert.rejects(run(), /annotated release tag/);
    git.getRef = annotatedRef;
    const annotatedTag = git.getTag;
    git.getTag = async () => ({ data: { tag, message, object: { type: 'commit', sha: 'b'.repeat(40) } } });
    await assert.rejects(run(), /tested commit/);
    git.getTag = annotatedTag;
    for (message of ['', 'Configuration: current 2, supported 1']) await assert.rejects(run(), /Configuration/);
    assert.equal(releases.length, 0);
    message = annotation;
    // Lose the first upload response before publication, leaving a recoverable draft.
    const upload = repos.uploadReleaseAsset;
    repos.uploadReleaseAsset = async params => {
        await upload(params);
        throw new Error('simulated interruption');
    };
    await assert.rejects(run(), /simulated interruption/);
    assert.equal(releases.length, 1);
    assert.equal(releases[0].draft, true);
    assert.equal(assets.length, 1);
    const draftBody = releases[0].body;
    repos.uploadReleaseAsset = upload;
    await run();
    await run();
    assert.equal(releases[0].body, draftBody);
    assert.equal(releases.length, 1);
    assert.equal(assets.length, 3);
    const [release] = releases;
    assert.equal(release.draft, false);
    assert.equal(release.body.split('\n').filter(text => text === line).length, 1);
    assert.match(release.body, /<!-- sharecontrol-release-schema: 1 -->/);
    assert.match(release.body, /Generated notes/);
    console.log(tag, qualification.commit, assets[0].digest, release.body);
    release.body += '\n' + line;
    await assert.rejects(run(), /Configuration/);
});
