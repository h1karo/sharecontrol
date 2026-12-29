import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const catalogPath = fileURLToPath(new URL('../../platforms/adapters.json', import.meta.url));
const requiredFields = ['id', 'jar', 'java', 'versions'];
const allowedFields = new Set([...requiredFields, 'platforms', 'minimumJava']);
const adapterIdPattern = /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/u;
export const jarNamePattern = /^ShareControl-[A-Za-z0-9][A-Za-z0-9._-]*\.jar$/u;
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
    return value.map((adapter, index) => validateAndRegisterAdapter(adapter, index, ids, jarNames));
}

function registerUnique(seen, value, label) {
    const normalized = value.toLowerCase();
    if (seen.has(normalized)) {
        invalidCatalog(`duplicate ${label} ${value}`);
    }
    seen.add(normalized);
}

function validateAndRegisterAdapter(adapter, index, ids, jarNames) {
    if (!adapter || typeof adapter !== 'object' || Array.isArray(adapter)) {
        invalidCatalog(`entry ${index} must be an object`);
    }

    const keys = Object.keys(adapter);
    if (keys.some(key => !allowedFields.has(key)) || requiredFields.some(key => !Object.hasOwn(adapter, key))) {
        invalidCatalog(`entry ${index} requires id, jar, java and versions, with optional platforms and minimumJava`);
    }

    const { id, jar, java, versions } = adapter;
    if (typeof id !== 'string' || !adapterIdPattern.test(id)) {
        invalidCatalog(`entry ${index} has an unsafe adapter id`);
    }
    registerUnique(ids, id, 'adapter id');

    if (typeof jar !== 'string' || !jarNamePattern.test(jar)) {
        invalidCatalog(`adapter ${id} has an unsafe JAR filename`);
    }
    registerUnique(jarNames, jar, 'JAR filename');

    if (!Number.isSafeInteger(java) || java <= 0) {
        invalidCatalog(`adapter ${id} has an invalid Java version`);
    }
    const result = { id, jar, java, versions: serverVersions(id, versions) };
    if (Object.hasOwn(adapter, 'minimumJava')) {
        const minimum = adapter.minimumJava;
        if (!Number.isSafeInteger(minimum) || minimum < 1 || minimum > java) {
            invalidCatalog(`adapter ${id} has an invalid minimumJava for test JDK ${java}`);
        }
        result.minimumJava = minimum;
    }
    if (Object.hasOwn(adapter, 'platforms')) {
        const types = Array.isArray(adapter.platforms) ? Array.from(adapter.platforms) : [];
        if (!types.length || types.some(type => typeof type !== 'string' || !adapterIdPattern.test(type)) ||
            new Set(types).size !== types.length) {
            invalidCatalog(`adapter ${id} must list distinct platform identifiers`);
        }
        result.platforms = types;
    }
    return result;
}

function serverVersions(id, versions) {
    const supportedVersions = Array.isArray(versions) ? Array.from(versions) : [];
    if (supportedVersions.length === 0 ||
        supportedVersions.some(version => typeof version !== 'string' || !versionPattern.test(version))) {
        invalidCatalog(`adapter ${id} must list one or more safe dotted server versions`);
    }
    if (new Set(supportedVersions).size !== supportedVersions.length) {
        invalidCatalog(`adapter ${id} lists a server version more than once`);
    }

    return supportedVersions;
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
