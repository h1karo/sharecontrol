import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { checkPackagedConfiguration } from '../../../scripts/release/configuration.mjs';
import { parseQualification, verifyQualification, verifyConfiguration } from './qualification.mjs';
import { artifact, checks, commit, environment, evidence, file, jar, line, manifest, report, result, version } from './fixtures/candidate.mjs';
import { hash, rehearsal } from './fixtures/promotion.mjs';

test('requires complete results for the tested commit, JAR and runtime', () => {
    const verify = input => verifyQualification(parseQualification(JSON.stringify(input)), commit, version, [artifact]);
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

test('repeated qualification prepares the same release bytes as protected promotion', async t => {
    const { directory, source, qualification, assets, select, run } = await rehearsal(t);
    const sourceFile = join(directory, '..', 'source.json');
    const reportFile = join(directory, '..', 'report.json');
    await writeFile(sourceFile, JSON.stringify(source));
    const cli = fileURLToPath(new URL('../../../qualification/report.mjs', import.meta.url));
    const args = [cli, directory, commit, version, '--source', sourceFile];
    const generate = () => execFileSync(process.execPath, args, { encoding: 'utf8', stdio: 'pipe' });

    const template = generate();
    const pending = JSON.parse(template);
    assert.deepEqual(pending.source, source);
    assert.deepEqual(pending.results, [{
        ...result, gates: Object.fromEntries(checks.map(name => [name, { status: 'pending', evidence: '' }])),
    }]);
    assert.equal(generate(), template);
    const validate = () => execFileSync(process.execPath, [...args, reportFile], { encoding: 'utf8', stdio: 'pipe' });
    await writeFile(reportFile, JSON.stringify({ ...qualification, source: { ...source, runId: source.runId + 1 } }));
    assert.throws(validate, /Different candidate source/);
    await writeFile(reportFile, JSON.stringify(qualification));
    const accepted = validate();
    assert.ok(accepted.includes('Qualification-SHA256: ' + hash(JSON.stringify(qualification))));

    const checksum = Buffer.from(`${evidence.sha256} *${file}\n`);
    assert.deepEqual(await readFile(join(directory, 'sharecontrol-release.json')), manifest);
    assert.deepEqual(await readFile(join(directory, file + '.sha256')), checksum);
    assert.deepEqual(manifest, await readFile(join(directory, file + '.manifest.json')));
    await select();
    await run();
    assert.deepEqual(assets.map(asset => asset.digest), [jar, checksum, manifest].map(bytes => 'sha256:' + hash(bytes)));
});
