import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { mkdtemp, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { readAdapters, validateAdapters } from '../../../scripts/release/adapters.mjs';
import { changedPaths, selectAdapters, validateAdapterInventory } from './adapter-matrix.mjs';

const scriptPath = fileURLToPath(new URL('./adapter-matrix.mjs', import.meta.url));
const paper = { id: 'paper', jar: 'ShareControl-Paper26.3.jar', java: 25, minimumJava: 25, versions: ['26.3'] };
const velocity = { id: 'velocity', jar: 'ShareControl-Velocity.jar', java: 25, versions: ['1.21.4', '1.21.5'] };

function runGit(cwd, ...args) {
    return execFileSync('git', args, { cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
}

async function gitRepository(t) {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-adapter-matrix-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    runGit(directory, 'init', '--quiet', '-b', 'main');
    runGit(directory, 'config', 'user.name', 'Adapter Matrix Test');
    runGit(directory, 'config', 'user.email', 'adapter-matrix@example.invalid');
    return directory;
}

async function putFile(root, relativePath, contents) {
    const path = join(root, ...relativePath.split('/'));
    await mkdir(dirname(path), { recursive: true });
    await writeFile(path, contents);
}

function commitAll(root, message) {
    runGit(root, 'add', '--all');
    runGit(root, 'commit', '--quiet', '-m', message);
    return runGit(root, 'rev-parse', 'HEAD');
}

async function runCli(root, outputPath, ...args) {
    const result = spawnSync(process.execPath, [scriptPath, ...args], {
        cwd: root,
        encoding: 'utf8',
        env: { ...process.env, GITHUB_OUTPUT: outputPath },
    });
    assert.equal(result.status, 0, result.stderr || result.error?.message);
    return readFile(outputPath, 'utf8');
}

function matrixOutput(text) {
    const lines = text.trimEnd().split('\n');
    const matrix = JSON.parse(lines.find(line => line.startsWith('matrix=')).slice('matrix='.length));
    const hasAdapters = lines.find(line => line.startsWith('has-adapters=')).slice('has-adapters='.length) === 'true';
    return { matrix, hasAdapters };
}

test('reads the canonical catalog relative to the module and returns validated data', async () => {
    const adapters = await readAdapters();
    const source = JSON.parse(await readFile(new URL('../../../platforms/adapters.json', import.meta.url), 'utf8'));
    assert.deepEqual(adapters, validateAdapters(source));
});

test('validates catalog structure, safe names, collisions, and supported versions', () => {
    assert.throws(() => validateAdapters({ include: [paper] }), /top-level array/);
    assert.throws(() => validateAdapters([{ ...paper, id: '../paper' }]), /unsafe adapter id/);
    assert.throws(() => validateAdapters([{ ...paper, jar: `../${paper.jar}` }]), /unsafe JAR filename/);
    assert.throws(() => validateAdapters([{ ...paper, jar: `${paper.jar}/../other.jar` }]), /unsafe JAR filename/);
    assert.throws(() => validateAdapters([{ ...paper, versions: ['26.3', '26.3'] }]), /more than once/);
    assert.throws(() => validateAdapters([{ ...paper, versions: ['26.3/../../other'] }]), /safe dotted server versions/);
    assert.throws(() => validateAdapters([{ ...paper, versions: new Array(1) }]), /safe dotted server versions/);
    assert.throws(() => validateAdapters([paper, { ...paper, id: 'paper2' }]), /duplicate JAR filename/);
    assert.throws(() => validateAdapters([paper, { ...paper, jar: 'ShareControl-Other.jar' }]), /duplicate adapter id/);
    assert.throws(() => validateAdapters([{ ...paper, java: 25.5 }]), /invalid Java version/);
    assert.throws(() => validateAdapters([{ ...paper, minimumJava: 26 }]), /invalid minimumJava/);
    assert.throws(() => validateAdapters([{ ...paper, extra: true }]), /requires id, jar, java and versions/);
});

test('allows an adapter to declare the platform types it can verify', () => {
    const adapter = { ...paper, id: 'legacy', platforms: ['paper', 'fabric'] };
    assert.deepEqual(validateAdapters([adapter]), [adapter]);
    for (const platforms of [null, [], ['Bad ID'], ['paper', 'paper']]) {
        assert.throws(() => validateAdapters([{ ...adapter, platforms }]), /distinct platform identifiers/);
    }
});

test('all mode selects every adapter and runs shared checks once on the first row', () => {
    assert.deepEqual(selectAdapters([paper, velocity], { mode: 'all' }), [
        { ...paper, checkShared: true },
        { ...velocity, checkShared: false },
    ]);
});

test('validates catalog entries against buildable directories and adapter checkers', () => {
    assert.deepEqual(validateAdapterInventory([paper, velocity], ['paper', 'velocity'], ['paper', 'velocity']), [paper, velocity]);
    assert.throws(() => validateAdapterInventory([paper], ['paper', 'velocity'], ['paper']), /missing from platforms\/adapters\.json/);
    assert.throws(() => validateAdapterInventory([paper, velocity], ['paper'], ['paper', 'velocity']), /no buildable platforms/);
    assert.throws(() => validateAdapterInventory([paper, velocity], ['paper', 'velocity'], ['paper']), /check-<id>\.mjs/);
});

test('changing the packaged license rebuilds every adapter', () => {
    assert.deepEqual(selectAdapters([paper, velocity], { mode: 'changed', paths: ['LICENSE'] }), [
        { ...paper, checkShared: true },
        { ...velocity, checkShared: false },
    ]);
});

test('documentation-only changes skip adapters and adapter-only changes keep shared checks off', () => {
    assert.deepEqual(selectAdapters([paper, velocity], {
        mode: 'changed',
        paths: ['docs/release/criteria.md', 'README.md'],
    }), []);
    assert.deepEqual(selectAdapters([paper, velocity], {
        mode: 'changed',
        paths: ['platforms/velocity/src/main/VelocityAdapter.kt'],
    }), [{ ...velocity, checkShared: false }]);
});

test('mixed adapter and documentation changes select only the changed adapters', () => {
    assert.deepEqual(selectAdapters([paper, velocity], {
        mode: 'changed',
        paths: ['docs/specs/README.md', 'platforms/paper/src/main/PaperAdapter.kt', 'platforms/velocity/src/main/VelocityAdapter.kt'],
    }), [
        { ...paper, checkShared: false },
        { ...velocity, checkShared: false },
    ]);
});

test('shared, global, harness, and unknown paths select all adapters and shared checks once', () => {
    for (const path of [
        'core/src/main/Rule.kt',
        'messages/src/main/Formatter.kt',
        'updates/src/main/ReleaseClient.kt',
        'commands/src/main/InspectCommand.kt',
        'build.gradle.kts',
        '.github/workflows/ci.yml',
        'scripts/release/verify.sh',
        'scripts/release/java-runtime-version.mjs',
        'scripts/release/paper-tests-extra/shared.mjs',
        '.github/scripts/release/adapter-matrix.mjs',
        '.ai/tools/check.mjs',
        'unknown/new-area/file.txt',
        'platforms/unknown/src/main/Adapter.kt',
        'platforms/../core/build.gradle.kts',
    ]) {
        assert.deepEqual(selectAdapters([paper, velocity], { mode: 'changed', paths: [path] }), [
            { ...paper, checkShared: true },
            { ...velocity, checkShared: false },
        ], path);
    }
});

test('multiple supported versions stay together on each selected adapter row', () => {
    assert.deepEqual(selectAdapters([paper, velocity], {
        mode: 'changed',
        paths: ['platforms/velocity/build.gradle.kts'],
    }), [{ ...velocity, checkShared: false }]);
});

test('adapter-owned verification helpers select their registered adapter', () => {
    for (const [path, adapter] of [
        ['scripts/release/check-paper.mjs', paper],
        ['scripts/release/check-paper.test.mjs', paper],
        ['scripts/release/paper-server.mjs', paper],
        ['scripts/release/paper-process.mjs', paper],
        ['scripts/release/paper-tests/process.mjs', paper],
        ['.github/scripts/release/paper-evidence.test.mjs', paper],
        ['scripts/release/check-velocity.mjs', velocity],
        ['scripts/release/check-velocity.test.mjs', velocity],
        ['scripts/release/velocity-server.mjs', velocity],
    ]) {
        assert.deepEqual(selectAdapters([paper, velocity], { mode: 'changed', paths: [path] }), [
            { ...adapter, checkShared: false },
        ], path);
    }
});

test('all CLI mode emits every adapter for tag runs', async t => {
    const root = await gitRepository(t);
    const output = join(root, 'github-output.txt');
    const result = matrixOutput(await runCli(root, output, 'all'));
    assert.deepEqual(result.matrix.include, (await readAdapters()).map((adapter, index) => ({ ...adapter, checkShared: index === 0 })));
    assert.equal(result.hasAdapters, true);
});

test('changed CLI mode handles complete NUL-separated rename and deletion diffs', async t => {
    const root = await gitRepository(t);
    const [adapter] = await readAdapters();
    await putFile(root, `platforms/${adapter.id}/src/old.kt`, 'old adapter file');
    await putFile(root, `platforms/${adapter.id}/src/deleted.kt`, 'removed adapter file');
    await putFile(root, 'docs/removed.md', 'removed docs');
    const base = commitAll(root, 'base');

    await rename(join(root, `platforms/${adapter.id}/src/old.kt`), join(root, `platforms/${adapter.id}/src/new.kt`));
    await rm(join(root, `platforms/${adapter.id}/src/deleted.kt`));
    await rm(join(root, 'docs/removed.md'));
    await putFile(root, 'docs/added.md', 'added docs');
    const head = commitAll(root, 'rename and delete');
    const output = join(root, 'github-output.txt');
    const result = matrixOutput(await runCli(root, output, 'changed', base, head, 'two-dot'));

    assert.deepEqual(result.matrix.include, [{ ...adapter, checkShared: false }]);
    assert.equal(result.hasAdapters, true);
});

test('changed CLI mode skips adapters when the entire diff is documentation', async t => {
    const root = await gitRepository(t);
    await putFile(root, 'docs/first.md', 'first');
    const base = commitAll(root, 'base docs');
    await putFile(root, 'docs/second.md', 'second');
    const head = commitAll(root, 'more docs');
    const output = join(root, 'github-output.txt');
    const result = matrixOutput(await runCli(root, output, 'changed', base, head));

    assert.deepEqual(result.matrix.include, []);
    assert.equal(result.hasAdapters, false);
});

test('three-dot comparisons use the merge base for pull request changes', async t => {
    const root = await gitRepository(t);
    const [adapter] = await readAdapters();
    await putFile(root, 'docs/common.md', 'common');
    const common = commitAll(root, 'common base');
    runGit(root, 'checkout', '--quiet', '-b', 'feature');
    await putFile(root, `platforms/${adapter.id}/src/Adapter.kt`, 'adapter change');
    const head = commitAll(root, 'feature change');
    runGit(root, 'checkout', '--quiet', 'main');
    await putFile(root, 'core/src/main/Rule.kt', 'shared branch change');
    const base = commitAll(root, 'base branch change');
    assert.notEqual(common, base);

    const output = join(root, 'github-output.txt');
    const result = matrixOutput(await runCli(root, output, 'changed', base, head, 'three-dot'));
    assert.deepEqual(result.matrix.include, [{ ...adapter, checkShared: false }]);
});

test('all-zero and unavailable baselines fall back to the full matrix', async t => {
    const root = await gitRepository(t);
    await putFile(root, 'docs/readme.md', 'docs');
    const head = commitAll(root, 'head');
    const output = join(root, 'github-output.txt');
    const allZero = '0'.repeat(40);

    const newBranch = matrixOutput(await runCli(root, output, 'changed', allZero, head));
    assert.deepEqual(newBranch.matrix.include, (await readAdapters()).map((adapter, index) => ({ ...adapter, checkShared: index === 0 })));
    assert.equal(newBranch.hasAdapters, true);

    await writeFile(output, '');
    const unavailable = matrixOutput(await runCli(root, output, 'changed', 'f'.repeat(40), head));
    assert.deepEqual(unavailable.matrix.include, (await readAdapters()).map((adapter, index) => ({ ...adapter, checkShared: index === 0 })));
    assert.equal(unavailable.hasAdapters, true);
});

test('the Git path reader preserves both sides of renames and deleted paths', async t => {
    const root = await gitRepository(t);
    await putFile(root, 'platforms/paper/src/moved.kt', 'moved');
    await putFile(root, 'platforms/velocity/src/deleted.kt', 'deleted');
    const base = commitAll(root, 'base');
    await rename(join(root, 'platforms/paper/src/moved.kt'), join(root, 'platforms/velocity/src/moved.kt'));
    await rm(join(root, 'platforms/velocity/src/deleted.kt'));
    const head = commitAll(root, 'rename across adapters and deletion');

    const paths = await changedPaths(base, head, 'two-dot', root);
    assert.deepEqual(new Set(paths), new Set([
        'platforms/paper/src/moved.kt',
        'platforms/velocity/src/moved.kt',
        'platforms/velocity/src/deleted.kt',
    ]));
    assert.deepEqual(selectAdapters([paper, velocity], { mode: 'changed', paths }), [
        { ...paper, checkShared: false },
        { ...velocity, checkShared: false },
    ]);
});
