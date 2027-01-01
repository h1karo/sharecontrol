import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { scratch } from './scratch.mjs';

test('invalid inputs preserve prior evidence, but an unavailable JVM invalidates it', async t => {
    const directory = await scratch(t);
    const evidence = join(directory, 'paper.json');
    await writeFile(evidence, 'previous run');
    const script = fileURLToPath(new URL('../check-paper.mjs', import.meta.url));
    function verify(...args) {
        const result = spawnSync(process.execPath, [script, 'plugin.jar', '3.0.0', ...args], {
            cwd: directory,
            env: { PATH: directory, SHARECONTROL_EVIDENCE_OUTPUT: evidence },
            encoding: 'utf8',
            timeout: 10_000,
        });
        assert.ifError(result.error);
        assert.equal(result.status, 1, result.stderr);
        return result.stderr;
    }

    assert.match(verify('--minecraft', 'unsupported'), /Paper does not support Minecraft unsupported/);
    assert.equal(await readFile(evidence, 'utf8'), 'previous run');
    assert.match(verify(), /Paper check requires JDK .*ENOENT/s);
    await assert.rejects(readFile(evidence), { code: 'ENOENT' });
});
