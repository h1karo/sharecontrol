// The shipped template uses one unquoted top-level key. Paper validates the whole YAML on startup.
export function checkPackagedConfiguration(config) {
    const declarations = config.match(/^config-version[ \t]*:.*$/gmu);
    if (declarations?.length !== 1 || !/^config-version[ \t]*:[ \t]+1(?:[ \t]+#.*)?[ \t]*$/u.test(declarations[0])) {
        throw new Error('Expected configuration schema 1 in the packaged config.yml');
    }
}
