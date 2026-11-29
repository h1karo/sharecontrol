import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const catalogPath = fileURLToPath(new URL('../../platforms/adapters.json', import.meta.url));
const allowedFields = ['id', 'jar', 'java', 'versions'];
const adapterIdPattern = /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/u;
const jarNamePattern = /^[A-Za-z0-9][A-Za-z0-9._-]*\.jar$/u;
const versionPattern = /^(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))?$/u;

function invalidCatalog(message) {
    throw new Error(`Invalid adapter catalog: ${message}`);
}

export function validateAdapters(value) {
    if (!Array.isArray(value) || value.length === 0) {
        invalidCatalog('expected a non-empty top-level array');
    }

    const ids = new Set();
    const jarNames = new Set();
    return value.map((adapter, index) => {
        if (!adapter || typeof adapter !== 'object' || Array.isArray(adapter)) {
            invalidCatalog(`entry ${index} must be an object`);
        }

        const keys = Object.keys(adapter);
        if (keys.length !== allowedFields.length || allowedFields.some(key => !Object.hasOwn(adapter, key))) {
            invalidCatalog(`entry ${index} must contain exactly id, jar, java, and versions`);
        }

        const { id, jar, java, versions } = adapter;
        if (typeof id !== 'string' || !adapterIdPattern.test(id)) {
            invalidCatalog(`entry ${index} has an unsafe adapter id`);
        }
        const normalizedId = id.toLowerCase();
        if (ids.has(normalizedId)) {
            invalidCatalog(`duplicate adapter id ${id}`);
        }
        ids.add(normalizedId);

        if (typeof jar !== 'string' || !jarNamePattern.test(jar)) {
            invalidCatalog(`adapter ${id} has an unsafe JAR filename`);
        }
        const normalizedJar = jar.toLowerCase();
        if (jarNames.has(normalizedJar)) {
            invalidCatalog(`duplicate JAR filename ${jar}`);
        }
        jarNames.add(normalizedJar);

        if (!Number.isSafeInteger(java) || java <= 0) {
            invalidCatalog(`adapter ${id} has an invalid Java version`);
        }
        const supportedVersions = Array.isArray(versions) ? Array.from(versions) : [];
        if (supportedVersions.length === 0 ||
            supportedVersions.some(version => typeof version !== 'string' || !versionPattern.test(version))) {
            invalidCatalog(`adapter ${id} must list one or more safe dotted server versions`);
        }
        if (new Set(supportedVersions).size !== supportedVersions.length) {
            invalidCatalog(`adapter ${id} lists a server version more than once`);
        }

        return { id, jar, java, versions: supportedVersions };
    });
}

export async function readAdapters() {
    const contents = await readFile(catalogPath, 'utf8');
    let parsed;
    try {
        parsed = JSON.parse(contents);
    } catch (error) {
        throw new Error(`Could not parse adapter catalog ${catalogPath}: ${error.message}`, { cause: error });
    }
    return validateAdapters(parsed);
}
