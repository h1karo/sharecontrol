import { once } from 'node:events';
import { createInterface } from 'node:readline';
import { paperRuntime } from './paper-server.mjs';

export function paperSignals(version, build, javaRuntime) {
    let runtimeSeen = false;
    let buildSeen = false;
    let enabled = false;
    let stopRequested = false;
    let disabled = false;

    function observe(line) {
        let failure;
        if (/\bERROR\b.*ShareControl|Error occurred while (?:enabling|disabling) ShareControl|Exception in thread "sharecontrol-/i.test(line)) {
            failure ??= line;
        }

        const runtime = paperRuntime(line);
        if (runtime) {
            if (runtime !== javaRuntime) {
                failure ??= `Expected Java ${javaRuntime}, observed ${runtime}`;
            }

            runtimeSeen = true;
        }

        const startup = line.match(/\[bootstrap\] Loading Paper (\S+) .* for Minecraft (\S+)\s*$/);
        if (startup) {
            if (startup[1].startsWith(`${build.minecraft}-${build.id}-`) && startup[2] === build.minecraft) {
                buildSeen = true;
            } else {
                failure ??= `Expected Paper ${build.minecraft}-${build.id}, observed: ${startup[0]}`;
            }
        }

        if (line.trimEnd().endsWith(`[ShareControl] Enabling ShareControl v${version}`)) {
            enabled = true;
        }

        if (line.trimEnd().endsWith(`[ShareControl] Disabling ShareControl v${version}`)) {
            if (!stopRequested || disabled) {
                failure ??= 'ShareControl disabled outside the requested shutdown';
            }

            disabled = true;
        }

        if (!stopRequested && /\bDone \(/.test(line)) {
            if (!runtimeSeen || !buildSeen || !enabled) {
                failure ??= 'Missing expected Java runtime, Paper build or plugin';
            }

            stopRequested = true;
            return { stop: true, failure };
        }

        return { stop: false, failure };
    }

    function complete(code, signal) {
        if (!stopRequested || !disabled || code !== 0 || signal !== null) {
            throw new Error(`Paper startup/shutdown incomplete (stop requested: ${stopRequested}, plugin disabled: ${disabled}, exit: ${code}, signal: ${signal})`);
        }
    }

    return { observe, complete };
}

export async function supervisePaper(child, signals, timeoutMs = 240_000) {
    let failure;
    child.stdin.on('error', error => { failure ??= error; });
    const watchdog = setTimeout(() => {
        const limit = timeoutMs === 240_000 ? 'four minutes' : `${timeoutMs} ms`;
        failure ??= new Error(`Paper did not complete startup and shutdown within ${limit}`);
        child.kill('SIGKILL');
    }, timeoutMs);

    try {
        for (const stream of [child.stdout, child.stderr]) {
            createInterface({ input: stream, crlfDelay: Infinity }).on('line', line => {
                console.log(line);
                const observation = signals.observe(line);
                if (observation.failure) {
                    failure ??= new Error(observation.failure);
                }

                if (observation.stop) {
                    child.stdin.write('stop\n');
                }
            });
        }

        const [code, signal] = await once(child, 'close');
        if (failure) {
            throw failure;
        }

        signals.complete(code, signal);
    } finally {
        clearTimeout(watchdog);
    }
}
