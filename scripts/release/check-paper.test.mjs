import assert from 'node:assert/strict';
import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { setImmediate } from 'node:timers/promises';
import { paperSignals, supervisePaper } from './paper-process.mjs';
import { getPaperJar } from './paper-server.mjs';
import { javaRuntimeFeature } from './java-runtime-version.mjs';

const minecraft = '26.12';
const endpoint = `https://fill.papermc.io/v3/projects/paper/versions/${minecraft}/builds`;

async function scratch(t) {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-paper-test-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    return directory;
}

function build(id, bytes = `server-build-${id}`, channel = 'STABLE') {
    const download = {
        url: `https://fill-data.papermc.io/paper-${id}.jar`,
        checksums: { sha256: createHash('sha256').update(bytes).digest('hex') },
    };
    return { id, channel, downloads: { 'server:default': download } };
}

function unexpectedRequest(url) {
    assert.fail(`Unexpected request for ${url}`);
}

test('Java runtime validation matches Runtime.Version.parse', async t => {
    const versions = [
        '25.0.5.1+2-LTS', '25.0.5', '25.0.0.5', '25+-LTS', '25-ea-LTS',
        '25-ea+1-LTS', '25.2147483647', '25.0', '25.1.0', '25.01',
        '25.2147483648', '25+2147483648', '25+', '25+00', '25-ea+-LTS',
        '25-a.b', '25\n',
    ];
    const javaVersion = spawnSync('java', ['-version'], { encoding: 'utf8', windowsHide: true, timeout: 10_000, killSignal: 'SIGKILL' });
    const output = `${javaVersion.stdout ?? ''}${javaVersion.stderr ?? ''}`;
    const feature = Number(output.match(/version "(\d+)/i)?.[1]);
    if (javaVersion.error || javaVersion.status !== 0 || !Number.isInteger(feature) || feature < 11) {
        t.skip('Requires a JDK 11 or later with source-file mode');
        return;
    }

    const directory = await scratch(t);
    const sourcePath = join(directory, 'RuntimeVersionProbe.java');
    await writeFile(sourcePath, [
        'class RuntimeVersionProbe {',
        '  public static void main(String[] versions) {',
        '    for (String version : versions) {',
        '      try {',
        '        System.out.println(Runtime.Version.parse(version).feature());',
        '      } catch (RuntimeException failure) {',
        '        System.out.println("invalid");',
        '      }',
        '    }',
        '  }',
        '}',
        '',
    ].join('\n'));

    const actual = execFileSync('java', [sourcePath, ...versions], {
        encoding: 'utf8',
        windowsHide: true,
    }).trimEnd().split(/\r?\n/u);
    const expected = versions.map(version => javaRuntimeFeature(version)?.toString() ?? 'invalid');
    assert.deepEqual(actual, expected);
});

test('selects the highest stable build for exactly the requested version and identifies both requests', async t => {
    const directory = await scratch(t);
    const destination = join(directory, 'server.jar');
    const stable = build(11);
    const { url, checksums } = stable.downloads['server:default'];
    const requests = [];
    const request = async (address, options) => {
        requests.push(address);
        assert.match(options.headers['User-Agent'], /^ShareControl\S* \(https:\/\/github\.com\/h1karo\/sharecontrol\)$/);
        assert.equal(options.redirect, 'error');
        if (address === endpoint) return Response.json([build(12, 'alpha', 'ALPHA'), build(9), stable]);
        if (address === url) return new Response('server-build-11');
        unexpectedRequest(address);
    };

    assert.deepEqual(await getPaperJar(minecraft, destination, { request }), { minecraft, id: 11, url, sha256: checksums.sha256 });
    assert.deepEqual(requests, [endpoint, url]);
    assert.equal(await readFile(destination, 'utf8'), 'server-build-11');
});

test('fails when the selected Minecraft version has no stable build', async t => {
    const directory = await scratch(t);
    const request = async url => {
        assert.equal(url, endpoint);
        return Response.json([build(12, 'experimental', 'BETA')]);
    };

    await assert.rejects(
        getPaperJar(minecraft, join(directory, 'server.jar'), { request }),
        /No stable Paper build for Minecraft 26\.12/,
    );
});

test('rejects unusable Fill responses without falling back to an older build', async t => {
    const directory = await scratch(t);
    const cases = [
        ['HTTP error', new Response('busy', { status: 503 }), /HTTP 503/],
        ['invalid JSON', new Response('<html>unexpected document</html>'), SyntaxError],
        ['error object', Response.json({ ok: false }), /Invalid PaperMC build list/],
        ['invalid build id', Response.json([build(null)]), /Invalid PaperMC build list/],
        ['duplicate build id', Response.json([build(1), build(1)]), /Invalid PaperMC build list/],
        ['missing download', Response.json([build(1), { id: 2, channel: 'STABLE' }]), /Invalid Paper .* download metadata/],
        ['invalid hash', Response.json([build(1), {
            id: 2,
            channel: 'STABLE',
            downloads: { 'server:default': {
                ...build(2).downloads['server:default'],
                checksums: { sha256: 'f00' },
            } },
        }]), /Invalid Paper .* download metadata/],
        ['unexpected download origin', Response.json([{
            id: 2,
            channel: 'STABLE',
            downloads: { 'server:default': {
                ...build(2).downloads['server:default'],
                url: 'https://elsewhere.example/paper.jar',
            } },
        }]), /Invalid Paper .* download metadata/],
    ];
    for (const [name, response, expected] of cases) {
        await t.test(name, async () => {
            const request = async url => {
                assert.equal(url, endpoint);
                return response;
            };
            await assert.rejects(getPaperJar(minecraft, join(directory, 'server.jar'), { request }), expected);
        });
    }
});

test('a failed download leaves a run pinned, retries its build and rechecks reused bytes', async t => {
    const directory = await scratch(t);
    const cacheDirectory = join(directory, 'cache');
    const server = join(cacheDirectory, 'paper', minecraft, 'server.jar');
    const stable = build(17);
    const { url } = stable.downloads['server:default'];
    const initial = async address => {
        if (address === endpoint) return Response.json([stable]);
        if (address === url) return new Response('corrupt download');
        unexpectedRequest(address);
    };

    await assert.rejects(
        getPaperJar(minecraft, join(directory, 'first.jar'), { cacheDirectory, request: initial }),
        /Paper 26\.12-17 SHA-256 mismatch/,
    );
    await assert.rejects(readFile(server), { code: 'ENOENT' });
    const retry = async address => {
        assert.equal(address, url, 'retry must use the recorded build without asking for latest again');
        return new Response('server-build-17');
    };
    const selected = await getPaperJar(minecraft, join(directory, 'retry.jar'), { cacheDirectory, request: retry });
    assert.equal(selected.id, 17);
    assert.equal(await readFile(server, 'utf8'), 'server-build-17');
    const nextRunInJob = await getPaperJar(minecraft, join(directory, 'sibling.jar'), {
        cacheDirectory, request: unexpectedRequest,
    });
    assert.deepEqual(nextRunInJob, selected);

    await writeFile(server, 'corrupt cached copy');
    await assert.rejects(
        getPaperJar(minecraft, join(directory, 'bad-cache.jar'), { cacheDirectory, request: unexpectedRequest }),
        /Paper 26\.12-17 SHA-256 mismatch/,
    );
});

test('concurrent verifiers of a Minecraft version converge on one pinned build', async t => {
    const directory = await scratch(t);
    const cacheDirectory = join(directory, 'cache');
    const bothDiscovering = Promise.withResolvers();
    let discoveries = 0;
    const request = async address => {
        if (address === endpoint) {
            const candidate = build(++discoveries);
            if (discoveries === 2) bothDiscovering.resolve();
            await bothDiscovering.promise;
            return Response.json([candidate]);
        }
        const download = address.match(/^https:\/\/fill-data\.papermc\.io\/paper-([12])\.jar$/);
        if (download) return new Response(`server-build-${download[1]}`);
        unexpectedRequest(address);
    };
    const first = join(directory, 'first.jar');
    const second = join(directory, 'second.jar');
    const [left, right] = await Promise.all([
        getPaperJar(minecraft, first, { cacheDirectory, request }),
        getPaperJar(minecraft, second, { cacheDirectory, request }),
    ]);

    assert.deepEqual(left, right);
    assert.equal(await readFile(first, 'utf8'), `server-build-${left.id}`);
    assert.equal(await readFile(second, 'utf8'), `server-build-${left.id}`);
});

test('a caller-provided Paper JAR must match the stable build digest', async t => {
    const directory = await scratch(t);
    const cachedJar = join(directory, 'local.jar');
    const destination = join(directory, 'server.jar');
    const request = async url => {
        assert.equal(url, endpoint);
        return Response.json([build(17)]);
    };
    await writeFile(cachedJar, 'server-build-17');
    assert.equal((await getPaperJar(minecraft, destination, { cachedJar, request })).id, 17);

    await writeFile(cachedJar, 'server-build-16');
    await assert.rejects(getPaperJar(minecraft, destination, { cachedJar, request }), /SHA-256 mismatch/);
});

function fixtureServer(script, timeoutMs = 5000) {
    const child = spawn(process.execPath, ['-e', script], { windowsHide: true });
    const signals = paperSignals('3.0.0', { minecraft: '26.3', id: 273 }, '25.0.5.1+2-LTS');
    return { child, result: supervisePaper(child, signals, timeoutMs) };
}

test('requests stop after startup and waits for disable and a clean exit', async () => {
    const { child, result } = fixtureServer(`
        console.log('[bootstrap] Running Java 25 (Temurin 25.0.5.1+2-LTS; test)');
        console.log('[bootstrap] Loading Paper 26.3-273-stable (test) for Minecraft 26.3');
        console.log('[ShareControl] Enabling ShareControl v3.0.0');
        console.log('Done (1s)');
        process.stdin.once('data', data => {
            if (String(data) !== 'stop\\n') process.exit(2);
            console.log('[ShareControl] Disabling ShareControl v3.0.0');
            process.stdin.destroy();
        });
    `);
    await result;
    assert.equal(child.exitCode, 0);
});

test('rejects early exit and preserves the first server error', async () => {
    const { child, result } = fixtureServer("console.error('ERROR enabling ShareControl'); process.exitCode = 7");
    await assert.rejects(result, /ERROR enabling ShareControl/);
    assert.equal(child.exitCode, 7);
    await assert.rejects(fixtureServer('process.exit(0)').result, /incomplete/);
});

test('a stalled server is reaped before timeout is reported', async () => {
    const { child, result } = fixtureServer('setInterval(() => {}, 1000)', 250);
    await assert.rejects(result, /within 250 ms/);
    assert.ok(child.signalCode !== null || child.exitCode !== null);
});

test('reports the first failure across server output, stdin and timeout, after close', async t => {
    for (const first of ['server', 'stdin', 'timeout']) {
        await t.test(first, async () => {
            const child = new EventEmitter();
            child.stdin = new PassThrough();
            child.stdout = new PassThrough();
            child.stderr = new PassThrough();
            const killed = Promise.withResolvers();
            child.kill = killed.resolve;
            const signals = paperSignals('3.0.0', { minecraft: '26.3', id: 273 }, '25.0.5.1+2-LTS');
            const result = supervisePaper(child, signals, 20);
            const settled = result.then(() => 'resolved', () => 'rejected');
            const serverFailure = () => child.stderr.write('ERROR enabling ShareControl\n');
            const writeFailure = () => child.stdin.emit('error', new Error('stop write failed'));
            if (first === 'stdin') {
                writeFailure();
            }

            if (first !== 'timeout') {
                serverFailure();
                writeFailure();
            }

            assert.equal(await killed.promise, 'SIGKILL');
            serverFailure();
            child.stdout.end();
            child.stderr.end();
            assert.equal(await Promise.race([settled, setImmediate('pending')]), 'pending');
            child.emit('close', null, 'SIGKILL');
            const errors = { server: /ERROR enabling ShareControl/, stdin: /stop write failed/, timeout: /within 20 ms/ };
            await assert.rejects(result, errors[first]);
        });
    }
});
