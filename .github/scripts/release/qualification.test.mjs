import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { checkPackagedConfiguration } from '../../../scripts/release/configuration.mjs';
import { getFloorJar, paperFloor, paperRuntime, releaseBuilds } from '../../../scripts/release/paper-server.mjs';
import { qualificationLine, prepareTag, verifyDownloads, verifyPromotion } from './candidate.mjs';
import { publish } from './publish.mjs';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { verifyQualification, verifyConfiguration } from './qualification.mjs';

const line = 'Configuration: current 1, supported 1';
const commit = 'a'.repeat(40);
const file = 'ShareControl-Paper26.3.jar';
const jar = Buffer.from('sample');
const version = '3.0.0';
const identity = {
    repository: 'owner/repo', workflow: '.github/workflows/release.yml', workflowId: 7,
    runId: 456, attempt: 1, tag: 'v3.0.0-rc.1', tagObject: 'c'.repeat(40), commit,
};
const environment = { minecraftVersion: '26.3', platform: { type: 'paper', version: '273' }, javaRuntime: '25.0.5.1+2-LTS' };
const evidence = {
    source: identity, servers: [{ ...paperFloor, latest: true }],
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
        { commit: 'b'.repeat(40) }, { version: '3.0.1' }, { results: [] }, { results: [result, result] },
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

test('checks one numeric template version independently of YAML comments', () => {
    checkPackagedConfiguration('config-version: 1\n');
    checkPackagedConfiguration('# header\r\nconfig-version:   1  # schema for 3.x\r\n');
    for (const config of ['# config-version: 1', 'config-version: 2', 'config-version: "1"',
        'config-version: 1#text', 'config-version: 1\nconfig-version : 1']) {
        assert.throws(() => checkPackagedConfiguration(config), /configuration schema/);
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
    const files = [];
    for (const name of [file, file + '.evidence.json', file + '.manifest.json']) {
        const bytes = await readFile(join(directory, name));
        files.push({
            name, id: files.length + 1, size: bytes.length, expiresAt: '2099-01-01T00:00:00Z',
            sha256: createHash('sha256').update(bytes).digest('hex'),
        });
    }
    let qualification = { ...report, source: { ...identity, artifacts: files } };
    let annotation = line + '\n' + qualificationLine(qualification);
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
        for (const key of ['TAG', 'TAG_OBJECT', 'TESTED_COMMIT', 'RELEASE_VERSION', 'SHARECONTROL_QUALIFICATION']) {
            if (previous[key] === undefined) delete process.env[key];
            else process.env[key] = previous[key];
        }
    });
    Object.assign(process.env, { TAG_OBJECT: 'd'.repeat(40), TESTED_COMMIT: qualification.commit, TAG: tag, RELEASE_VERSION: qualification.version });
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
    const source = qualification.source;
    const [owner, repo] = source.repository.split('/');
    const context = { repo: { owner, repo }, serverUrl: 'https://github.com', runId: 1 };
    const git = {
        getRef: async ({ ref }) => ({ data: { object: ref === 'heads/release' ? { type: 'commit', sha: source.commit } : {
            type: 'tag', sha: ref === 'tags/' + tag ? process.env.TAG_OBJECT : source.tagObject,
        } } }),
        getTag: async ({ tag_sha }) => ({ data: {
            ...(tag_sha !== process.env.TAG_OBJECT ? { tag: source.tag, message: line } : { tag, message }),
            object: { type: 'commit', sha: qualification.commit },
        } }),
    };
    repos.compareCommitsWithBasehead = async () => ({ data: { merge_base_commit: { sha: qualification.commit } } });
    const repository = { full_name: source.repository };
    const producer = {
        id: source.runId, workflow_id: source.workflowId, path: source.workflow, run_attempt: 1,
        event: 'push', head_branch: source.tag, head_sha: source.commit, repository, head_repository: repository,
        conclusion: 'success', status: 'completed',
    };
    const inventory = source.artifacts.map(row => ({
        name: row.name, id: row.id, size_in_bytes: row.size, expires_at: row.expiresAt,
        digest: 'sha256:' + row.sha256, expired: false,
    }));
    const actions = {
        getWorkflow: async () => ({ data: { id: source.workflowId, path: source.workflow } }),
        getWorkflowRun: async () => ({ data: producer }),
        listWorkflowRunArtifacts: async () => ({ data: { total_count: inventory.length, artifacts: inventory } }),
    };
    const github = {
        rest: { git, repos, actions },
        paginate: async method => method === repos.listReleases ? releases : assets,
        graphql: async () => ({ repository: { releases: { nodes: [], pageInfo: {} } } }),
    };
    const run = () => publish({ github, context, directory });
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
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(qualification);
    await verifyPromotion(github, context);
    await assert.rejects(verifyDownloads(directory, { ...source, artifacts: source.artifacts.map(row =>
        row.name === file ? { ...row, sha256: '0'.repeat(64) } : row) }, source.commit, qualification.version), /bytes changed/);
    await assert.rejects(verifyDownloads(directory, { ...source, runId: source.runId + 1 },
        source.commit, qualification.version), /another candidate/);
    const stale = structuredClone(qualification);
    stale.results[0].gates.mining.evidence += '/different';
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(stale);
    await assert.rejects(run(), /does not bind/);
    process.env.SHARECONTROL_QUALIFICATION = JSON.stringify(qualification);
    for (const change of [
        { conclusion: 'failure' }, { status: 'in_progress' }, { head_branch: 'release' },
        { head_repository: { full_name: 'fork/repo' } }, { repository: { full_name: 'other/repo' } },
        { event: 'pull_request' }, { workflow_id: -1 }, { path: 'ci.yml' }, { run_attempt: 2 },
        { head_sha: 'b'.repeat(40) }, { id: -1 },
    ]) {
        actions.getWorkflowRun = async () => ({ data: { ...producer, ...change } });
        await assert.rejects(run(), /workflow run/);
    }
    actions.getWorkflowRun = async () => ({ data: producer });
    const original = inventory[0];
    for (const change of [
        { expired: true }, { expires_at: '2000-01-01' }, { id: inventory[1].id },
        { digest: 'sha256:' + '0'.repeat(64) }, { size_in_bytes: 0 }, { name: inventory[1].name },
    ]) {
        inventory[0] = { ...original, ...change };
        await assert.rejects(run(), /artifacts|inventory/);
    }
    inventory[0] = original;
    inventory.push(original);
    await assert.rejects(run(), /artifacts/);
    inventory.pop();
    const history = repos.compareCommitsWithBasehead;
    repos.compareCommitsWithBasehead = async () => ({ data: { merge_base_commit: { sha: 'old' } } });
    await assert.rejects(run(), /release history/);
    repos.compareCommitsWithBasehead = history;
    const annotatedRef = git.getRef;
    git.getRef = async () => ({ data: { object: { type: 'commit', sha: qualification.commit } } });
    await assert.rejects(run(), /annotated release tag/);
    git.getRef = async () => ({ data: { object: { type: 'tag', sha: 'f'.repeat(40) } } });
    await assert.rejects(run(), /Candidate tag moved/);
    git.getRef = annotatedRef;
    const annotatedTag = git.getTag;
    git.getTag = async () => ({ data: { tag, message, object: { type: 'commit', sha: 'b'.repeat(40) } } });
    await assert.rejects(run(), /tested commit/);
    git.getTag = annotatedTag;
    for (message of ['', 'Configuration: current 2, supported 1']) await assert.rejects(run(), /Configuration/);
    for (message of [line, annotation + '\n' + qualificationLine(qualification)]) {
        await assert.rejects(run(), /does not bind/);
    }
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
    assert.ok(draftBody.includes('/actions/runs/' + source.runId));
    repos.uploadReleaseAsset = async params => {
        await upload(params);
        producer.run_attempt = 2;
    };
    await assert.rejects(run(), /workflow run/);
    assert.equal(assets.length, 2);
    assert.equal(releases[0].draft, true);
    producer.run_attempt = 1;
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

test('routes only fresh direct annotated pushes and refuses a second candidate attempt', async t => {
    const saved = { ...process.env };
    const env = {
        TAG: identity.tag, TAG_OBJECT: identity.tagObject, TESTED_COMMIT: commit,
        RELEASE_VERSION: version, GITHUB_RUN_ATTEMPT: '1',
    };
    Object.assign(process.env, env);
    t.after(() => {
        for (const key of Object.keys(env)) {
            if (saved[key] === undefined) delete process.env[key];
            else process.env[key] = saved[key];
        }
    });
    let sha = identity.tagObject;
    const github = { rest: {
        git: {
            getRef: async () => ({ data: { object: { type: 'tag', sha } } }),
            getTag: async () => ({ data: {
                tag: process.env.TAG, message: line, object: { type: 'commit', sha: commit },
            } }),
        },
        actions: { getWorkflow: async () => ({ data: { id: identity.workflowId } }) },
    } };
    const route = async change => {
        const output = {};
        await prepareTag(github, {
            payload: { created: true, deleted: false, forced: false, after: commit, ...change },
            repo: { owner: 'owner', repo: 'repo' }, ref: 'refs/tags/' + process.env.TAG, sha: commit, runId: identity.runId,
        }, { info() {}, setOutput: (key, value) => { output[key] = value; } });
        return output;
    };
    const candidate = await route();
    assert.equal(candidate.route, 'candidate');
    assert.deepEqual(JSON.parse(candidate.source), identity);
    for (const change of [{ created: false }, { deleted: true }, { forced: true }, { after: 'other' }]) {
        await assert.rejects(route(change), /new tag push/);
    }
    assert.equal((await route({ after: identity.tagObject })).route, 'candidate');
    await assert.rejects(route({ after: 'b'.repeat(40) }), /new tag push/);
    sha = 'e'.repeat(40);
    await assert.rejects(route(), /tag changed/);
    sha = identity.tagObject;
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(route(), /identity/);
    process.env.TAG = 'v3.0.0';
    assert.deepEqual(await route(), { route: 'stable' });
});

test('reads the JVM reported by the running Paper process', () => {
    const boot = '[05:18:08 INFO]: [bootstrap] Running Java 25 (OpenJDK 64-Bit Server VM 25.0.5.1+2-LTS; Eclipse Adoptium)';
    assert.equal(paperRuntime(boot), environment.javaRuntime);
    assert.notEqual(paperRuntime(boot.replace('+2-', '+3-')), environment.javaRuntime);
    assert.equal(paperRuntime('java.runtime.version = ' + environment.javaRuntime), undefined);
});

test('requires the floor and latest exactly once on the observed JVM', async () => {
    const floor = { ...paperFloor, latest: false };
    const latest = { ...floor, id: 278, sha256: 'a'.repeat(64), latest: true };
    const adapter = { id: 'paper', jar: file, java: 25, versions: ['26.3'] };
    const observed = [environment, { ...environment, platform: { type: 'paper', version: '278' } }];
    const check = (servers, testedEnvironments = observed) =>
        verifiedArtifact(version, adapter, { ...evidence, servers, testedEnvironments }, jar);
    assert.deepEqual(releaseBuilds(paperFloor), [paperFloor]);
    assert.deepEqual(releaseBuilds(latest), [paperFloor, latest]);
    assert.deepEqual(check([floor, latest]).testedEnvironments, observed);
    for (const pins of [undefined, [floor], [latest], [floor, floor], [latest, latest],
        [{ ...floor, sha256: latest.sha256 }, latest], [floor, { ...latest, id: 277 }]]) {
        assert.throws(() => check(pins));
    }
    assert.throws(() => check([latest], [observed[1]]));
    assert.throws(() => check([floor, latest], [environment, environment]));
    assert.throws(() => check([floor, latest], [environment, { ...observed[1], javaRuntime: '25' }]));
    await assert.rejects(getFloorJar('unused', async () => Response.json({
        id: 273, channel: 'STABLE', downloads: { 'server:default': {
            checksums: { sha256: latest.sha256 }, url: 'https://fill-data.papermc.io/wrong.jar',
        } },
    })), /floor metadata/);
});
