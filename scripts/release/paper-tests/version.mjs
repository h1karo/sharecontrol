import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { javaRuntimeFeature } from '../java-runtime-version.mjs';
import { scratch } from './scratch.mjs';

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
