import assert from 'node:assert/strict';
import { test } from 'node:test';
import { getFloorJar, paperFloor, paperRuntime, releaseBuilds } from '../../../scripts/release/paper-server.mjs';
import { verifiedArtifact } from './manifest.mjs';
import { environment, evidence, file, jar, version } from './fixtures/candidate.mjs';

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
    assert.throws(() => check([floor, latest], [...observed].reverse()));
    assert.throws(() => check([latest], [observed[1]]));
    assert.throws(() => check([floor, latest], [environment, environment]));
    assert.throws(() => check([floor, latest], [environment, { ...observed[1], javaRuntime: '25' }]));
    await assert.rejects(getFloorJar('unused', async () => Response.json({
        id: 273, channel: 'STABLE', downloads: { 'server:default': {
            checksums: { sha256: latest.sha256 }, url: 'https://fill-data.papermc.io/wrong.jar',
        } },
    })), /floor metadata/);
});
