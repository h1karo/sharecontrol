const versionPattern =
    /^([1-9]\d*(?:(?:\.0)*\.[1-9]\d*)*)(?:-([A-Za-z0-9]+))?(?:\+((?:0|[1-9]\d*)?))?(?:-([-A-Za-z0-9.]+))?$/u;
const maximumInteger = 2147483647;

/** Returns the Java feature version for strings accepted by Runtime.Version.parse. */
export function javaRuntimeFeature(value) {
    if (typeof value !== 'string') return undefined;
    const match = versionPattern.exec(value);
    if (!match || match[0] !== value) return undefined;

    const [, version, preRelease, build, optional] = match;
    if (value.includes('+')) {
        const hasBuild = build !== undefined && build !== '';
        const hasOptional = optional !== undefined;
        if (!hasBuild && (!hasOptional || preRelease)) return undefined;
    } else if (optional && !preRelease) {
        return undefined;
    }

    const components = version.split('.');
    if (components.some(component => Number(component) > maximumInteger)) return undefined;
    if (build !== undefined && Number(build) > maximumInteger) return undefined;

    return Number(components[0]);
}
