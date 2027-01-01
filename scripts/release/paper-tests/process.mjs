import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { test } from 'node:test';
import { setImmediate } from 'node:timers/promises';
import { paperSignals, supervisePaper } from '../paper-process.mjs';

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
