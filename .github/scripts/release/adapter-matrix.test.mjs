import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { readAdapters, validateAdapters } from '../../../scripts/release/adapters.mjs';

const paper = { id: 'paper', jar: 'ShareControl-Paper.jar', java: 25, versions: ['26.3'] };
const velocity = { id: 'velocity', jar: 'ShareControl-Velocity.jar', java: 25, versions: ['1.21.4', '1.21.5'] };

test('reads the canonical catalog relative to the module and returns validated data', async () => {
    const adapters = await readAdapters();
    const source = JSON.parse(await readFile(new URL('../../../platforms/adapters.json', import.meta.url), 'utf8'));
    assert.deepEqual(adapters, validateAdapters(source));
});

test('validates catalog structure, safe names, collisions, and supported versions', () => {
    assert.throws(() => validateAdapters({ include: [paper] }), /top-level array/);
    assert.throws(() => validateAdapters([{ ...paper, id: '../paper' }]), /unsafe adapter id/);
    assert.throws(() => validateAdapters([{ ...paper, jar: '../ShareControl-Paper.jar' }]), /unsafe JAR filename/);
    assert.throws(() => validateAdapters([{ ...paper, jar: 'ShareControl-Paper.jar/../other.jar' }]), /unsafe JAR filename/);
    assert.throws(() => validateAdapters([{ ...paper, versions: ['26.3', '26.3'] }]), /more than once/);
    assert.throws(() => validateAdapters([{ ...paper, versions: ['26.3/../../other'] }]), /safe dotted server versions/);
    assert.throws(() => validateAdapters([{ ...paper, versions: new Array(1) }]), /safe dotted server versions/);
    assert.throws(() => validateAdapters([paper, { ...paper, id: 'paper2' }]), /duplicate JAR filename/);
    assert.throws(() => validateAdapters([paper, { ...paper, jar: 'ShareControl-Other.jar' }]), /duplicate adapter id/);
    assert.throws(() => validateAdapters([{ ...paper, java: 25.5 }]), /invalid Java version/);
    assert.throws(() => validateAdapters([{ ...paper, extra: true }]), /exactly id, jar, java, and versions/);
});
