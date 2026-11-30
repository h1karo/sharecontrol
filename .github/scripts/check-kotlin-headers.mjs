import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';

const paths = execFileSync('git', ['ls-files', '-z', '--', '*.kt', '*.kts'], { encoding: 'utf8' });
const copyright = /^\/\/ SPDX-FileCopyrightText: \S/;
const license = '// SPDX-License-Identifier: GPL-3.0-or-later';

for (const path of paths.split('\0').filter(Boolean)) {
    const lines = readFileSync(path, 'utf8').split(/\r?\n/, 3);
    const start = lines[0].startsWith('#!') ? 1 : 0;
    if (!copyright.test(lines[start]) || lines[start + 1] !== license) {
        console.error(`${path}: expected SPDX-FileCopyrightText and GPL-3.0-or-later at the top of the file`);
        process.exitCode = 1;
    }
}
