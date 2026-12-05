import assert from 'node:assert/strict';
import test from 'node:test';
import { javaRuntimeFeature } from '../../../scripts/release/java-runtime-version.mjs';

const knownVersions = [
    ['25.0.5.1+2-LTS', 25],
    ['25.0.5', 25],
    ['25.0.0.5', 25],
    ['25+-LTS', 25],
    ['25-ea-LTS', 25],
    ['25-ea+1-LTS', 25],
    ['25.2147483647', 25],
    ['25.0', undefined],
    ['25.1.0', undefined],
    ['25.01', undefined],
    ['25.2147483648', undefined],
    ['25+2147483648', undefined],
    ['25+', undefined],
    ['25+00', undefined],
    ['25-ea+-LTS', undefined],
    ['25-a.b', undefined],
    ['25\n', undefined],
];

test('matches the canonical Java runtime version forms and integer bounds', () => {
    for (const [version, feature] of knownVersions) {
        assert.equal(javaRuntimeFeature(version), feature, version);
    }
});
