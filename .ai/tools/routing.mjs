import fs from "node:fs";
import path from "node:path";
import { parseArgs } from "node:util";
import { fileURLToPath } from "node:url";
import { contained, validateInclude } from "./checkout.mjs";

const MODULE_FILE = fs.realpathSync(fileURLToPath(import.meta.url));
const ROOT = path.resolve(path.dirname(MODULE_FILE), "../..");
const BEGIN = "<!-- BEGIN GENERATED RULES -->";
const END = "<!-- END GENERATED RULES -->";
const EXCLUDED = new Set(["00-governance.md", "01-rule-routing.md"]);
const MAX_CONTENT_BYTES = 512 * 1024;

function ruleError(file, field, message) {
  return new Error(file + ": " + field + ": " + message);
}

function repoPath(root, file) {
  return path.relative(root, file).split(path.sep).join("/");
}

function compareNames(left, right) {
  return left < right ? -1 : left > right ? 1 : 0;
}

function readRule(root, name) {
  const file = ".ai/rules/" + name;
  const source = fs.readFileSync(path.join(root, file), "utf8").replace(/^\uFEFF/, "");
  const lines = source.split(/\r?\n/);
  if (lines[0] !== "---") throw ruleError(file, "frontmatter", "expected opening --- delimiter on the first line");
  const closing = lines.indexOf("---", 1);
  if (closing < 0) throw ruleError(file, "frontmatter", "missing closing --- delimiter");

  const data = ruleMetadata(file, lines.slice(1, closing));
  const scope = ruleScope(file, data);
  const includes = Object.hasOwn(data, "includes") ? data.includes : [];
  if (!Array.isArray(includes)) throw ruleError(file, "includes", "must be an array of repo-relative Markdown paths");
  const documents = includes.map((value, index) =>
    validateInclude(root, value, (message) => ruleError(file, "includes[" + index + "]", message)));
  const title = ruleTitle(file, lines.slice(closing + 1));
  return { file, title, routing: data.routing.trim(), scope, includes: documents };
}

function ruleMetadata(file, lines) {
  let data;
  try {
    data = JSON.parse(lines.join("\n"));
  } catch (error) {
    throw ruleError(file, "frontmatter", "expected a JSON object (valid YAML flow syntax): " + error.message);
  }
  if (data === null || typeof data !== "object" || Array.isArray(data)) {
    throw ruleError(file, "frontmatter", "must be a JSON object");
  }
  for (const key of Object.keys(data)) {
    if (!["routing", "scope", "includes"].includes(key)) throw ruleError(file, key, "unknown field");
  }

  if (typeof data.routing !== "string" || !data.routing.trim() || /[\r\n]/.test(data.routing)) {
    throw ruleError(file, "routing", "must be a non-empty one-line human trigger");
  }

  return data;
}

function ruleScope(file, data) {
  let scopeData = {};
  if (Object.hasOwn(data, "scope")) {
    scopeData = data.scope;
    if (scopeData === null || typeof scopeData !== "object" || Array.isArray(scopeData)) {
      throw ruleError(file, "scope", "must be an object");
    }
  }
  for (const key of Object.keys(scopeData)) {
    if (!["paths", "contentPaths", "content", "commands"].includes(key)) {
      throw ruleError(file, "scope." + key, "unknown field");
    }
  }

  function readArray(key) {
    if (!Object.hasOwn(scopeData, key)) return [];
    const value = scopeData[key];
    if (!Array.isArray(value)) throw ruleError(file, "scope." + key, "must be an array of non-empty strings");
    return value.map((item, index) => {
      if (typeof item !== "string" || !item.trim()) throw ruleError(file, "scope." + key + "[" + index + "]", "must be a non-empty string");
      return item;
    });
  }

  const scope = {
    paths: readArray("paths"),
    contentPaths: readArray("contentPaths"),
    content: readArray("content"),
    commands: readArray("commands"),
  };
  if (Boolean(scope.content.length) !== Boolean(scope.contentPaths.length)) {
    throw ruleError(file, "scope.contentPaths", "scope.content and scope.contentPaths must both be non-empty or both be empty");
  }
  for (const key of ["content", "commands"]) {
    scope[key].forEach((source, index) => {
      try {
        new RegExp(source);
      } catch (error) {
        throw ruleError(file, "scope." + key + "[" + index + "]", "invalid JavaScript regular expression: " + error.message);
      }
    });
  }
  return scope;
}

function ruleTitle(file, lines) {
  let title = null;
  for (const line of lines) {
    if (!line.trim()) continue;
    const heading = line.match(/^ {0,3}#[ \t]+(.+)$/);
    if (heading) title = heading[1].replace(/[ \t]+#+[ \t]*$/, "").trim();
    break;
  }
  if (!title) throw ruleError(file, "title", "the first non-blank line after front matter must be a Markdown H1");
  return title;
}

/** Load sorted conditional rules from root/.ai/rules. */
export function loadRules(root) {
  const checkout = fs.realpathSync(path.resolve(root));
  const directory = path.join(checkout, ".ai", "rules");
  const names = fs.readdirSync(directory, { withFileTypes: true })
    .filter((entry) => entry.isFile() && entry.name.endsWith(".md") && !EXCLUDED.has(entry.name))
    .map((entry) => entry.name)
    .sort();
  return names.map((name) => readRule(checkout, name));
}

function escapeCell(value) {
  return String(value).replace(/\|/g, "\\|").replace(/[\r\n]+/g, " ").trim();
}

function linkTarget(file) {
  return path.posix.relative(".ai/rules", file).split("/").map(encodeURIComponent).join("/");
}

/** Replace only the content between the exact generated-rule marker lines. */
export function renderIndex(existingText, rules) {
  if (typeof existingText !== "string" || !Array.isArray(rules)) throw new TypeError("renderIndex expects text and a rules array");
  const lines = existingText.match(/[^\n]*\n|[^\n]+$/g) || [];
  const bare = lines.map((line) => line.replace(/\r?\n$/, ""));
  const starts = bare.flatMap((line, index) => line === BEGIN ? [index] : []);
  const ends = bare.flatMap((line, index) => line === END ? [index] : []);
  if (starts.length !== 1) throw new Error("expected exactly one line containing " + BEGIN);
  if (ends.length !== 1) throw new Error("expected exactly one line containing " + END);
  if (starts[0] >= ends[0] || !lines[starts[0]].endsWith("\n")) throw new Error(BEGIN + " must precede " + END + " on separate lines");

  const eol = lines[starts[0]].endsWith("\r\n") ? "\r\n" : "\n";
  const sorted = [...rules].sort((a, b) => compareNames(a.file, b.file));
  const rows = [
    "| When the task concerns | Read |",
    "| --- | --- |",
    ...sorted.map((rule) => "| " + escapeCell(rule.routing) + " | [" +
      escapeCell(rule.title.replace(/([\\[\]])/g, "\\$1")) + "](" + linkTarget(rule.file) + ") |"),
  ];
  return lines.slice(0, starts[0] + 1).join("") + rows.join(eol) + eol + lines.slice(ends[0]).join("");
}

function inputFile(root, raw) {
  if (typeof raw !== "string" || !raw.trim()) throw new Error("--file requires a non-empty path");
  const value = raw.trim();
  const normalized = value.replace(/[\\/]/g, path.sep);
  const absoluteInput = path.isAbsolute(normalized) || path.win32.isAbsolute(value);
  if (!absoluteInput && /^[a-z]:/i.test(value)) throw new Error("ambiguous drive-relative --file path: " + value);
  const absolute = path.resolve(absoluteInput ? normalized : path.join(root, normalized));
  if (!contained(root, absolute)) throw new Error("--file path is outside the checkout: " + value);
  if (absoluteInput) {
    let real;
    try {
      real = fs.realpathSync(absolute);
    } catch {
      throw new Error("absolute --file path must exist: " + value);
    }
    if (!contained(root, real)) throw new Error("absolute --file path resolves outside the checkout: " + value);
    if (!fs.statSync(real).isFile()) throw new Error("absolute --file path is not a regular file: " + value);
  }
  return { path: repoPath(root, absolute), absolute };
}

function readText(root, file) {
  if (!fs.existsSync(file.absolute)) return { text: null, notice: "file is missing" };
  const real = fs.realpathSync(file.absolute);
  if (!contained(root, real)) throw new Error("refusing to read outside the checkout: " + file.path);
  const stat = fs.statSync(real);
  if (!stat.isFile()) return { text: null, notice: "not a regular file" };
  if (stat.size > MAX_CONTENT_BYTES) return { text: null, notice: "content exceeds the 512 KiB scan limit" };

  let descriptor;
  try {
    descriptor = fs.openSync(real, "r");
    const buffer = Buffer.alloc(MAX_CONTENT_BYTES + 1);
    let length = 0;
    while (length < buffer.length) {
      const count = fs.readSync(descriptor, buffer, length, buffer.length - length, length);
      if (!count) break;
      length += count;
    }
    if (length > MAX_CONTENT_BYTES) return { text: null, notice: "content exceeds the 512 KiB scan limit" };
    const bytes = buffer.subarray(0, length);
    if (bytes.includes(0)) return { text: null, notice: "binary content was skipped" };
    return { text: new TextDecoder("utf-8", { fatal: true }).decode(bytes), notice: null };
  } catch (error) {
    return { text: null, notice: "content could not be read: " + error.message };
  } finally {
    if (descriptor !== undefined) fs.closeSync(descriptor);
  }
}

function normalizeFiles(root, rawFiles) {
  const inputs = new Map();
  for (const raw of rawFiles) {
    const file = inputFile(root, raw);
    inputs.set(file.path, file);
  }
  return [...inputs.values()];
}

function matchesPath(file, glob) {
  return path.posix.matchesGlob(file.path, glob.replace(/\\/g, "/"));
}

function matchFile(scope, file, read, reasons) {
  for (const glob of scope.paths) {
    if (matchesPath(file, glob)) {
      reasons.add("file " + file.path + " matched path glob " + JSON.stringify(glob));
    }
  }
  if (!scope.content.length || !scope.contentPaths.some((glob) => matchesPath(file, glob))) return;

  const text = read(file);
  if (text === null) return;
  for (const regex of scope.content) {
    if (new RegExp(regex).test(text)) {
      reasons.add("content in " + file.path + " matched /" + regex + "/");
    }
  }
}

function matchRule(scope, inputs, commands, read) {
  const reasons = new Set();
  for (const file of inputs) {
    matchFile(scope, file, read, reasons);
  }
  for (const command of commands) {
    for (const regex of scope.commands) {
      if (new RegExp(regex).test(command)) {
        reasons.add("command " + JSON.stringify(command) + " matched /" + regex + "/");
      }
    }
  }
  return [...reasons];
}

function orderedSelection(selected, reads) {
  const matches = selected.sort((a, b) => compareNames(a.rule.file, b.rule.file));
  const includes = [...new Set(matches.flatMap(({ rule }) => rule.includes))].sort();
  const notices = [...reads]
    .filter(([, result]) => result.text === null)
    .map(([file, result]) => [file, result.notice])
    .sort(([a], [b]) => compareNames(a, b));
  return { matches, includes, notices };
}

function selectRules(root, rules, rawFiles, commands) {
  const inputs = normalizeFiles(root, rawFiles);
  const reads = new Map();
  function read(file) {
    if (!reads.has(file.path)) {
      reads.set(file.path, readText(root, file));
    }
    return reads.get(file.path).text;
  }

  const selected = [];
  for (const rule of rules) {
    const reasons = matchRule(rule.scope, inputs, commands, read);
    if (reasons.length) selected.push({ rule, reasons });
  }
  return orderedSelection(selected, reads);
}

const HELP = "Usage:\n" +
  "  node .ai/tools/routing.mjs index [--check]\n" +
  "  node .ai/tools/routing.mjs select [--file <path>]... [--command <text>]...\n" +
  "  node .ai/tools/routing.mjs --help\n\n" +
  "index generates the conditional-rule table inside .ai/rules/01-rule-routing.md.\n" +
  "Use --check to report stale generated content without writing.\n" +
  "select unions repo-relative path, scoped content, and command-text matches.\n" +
  "--command is input text only; it is never executed. For semantic or intent-level work, consult the routing index.";

function options(args) {
  if (args.includes("--help") || args.includes("-h")) return { mode: "help" };
  const parsed = parseArgs({
    args,
    allowPositionals: true,
    options: {
      check: { type: "boolean" },
      file: { type: "string", multiple: true },
      command: { type: "string", multiple: true },
    },
  });
  const [mode, ...extra] = parsed.positionals;
  if (!mode || extra.length) throw new Error("provide exactly one command: index or select");
  if (mode === "index") {
    if ((parsed.values.file || []).length || (parsed.values.command || []).length) throw new Error("index does not accept --file or --command");
    return { mode, check: parsed.values.check === true };
  }
  if (mode === "select") {
    if (parsed.values.check) throw new Error("select does not accept --check");
    const files = parsed.values.file || [];
    const commands = parsed.values.command || [];
    if (!files.length && !commands.length) throw new Error("select needs at least one --file or --command");
    return { mode, files, commands };
  }
  throw new Error("unknown command: " + mode);
}

function runIndex(root, rules, check) {
  const file = path.join(root, ".ai", "rules", "01-rule-routing.md");
  if (!fs.lstatSync(file).isFile() || !contained(root, fs.realpathSync(file))) {
    throw new Error("Expected a regular routing index inside the checkout: " + file);
  }
  const current = fs.readFileSync(file, "utf8");
  const generated = renderIndex(current, rules);
  if (current === generated) {
    console.log("Rule index is up to date (" + rules.length + " conditional rules).");
  } else if (check) {
    console.error("Rule index is stale. Run node .ai/tools/routing.mjs index to regenerate it.");
    process.exitCode = 1;
  } else {
    const directory = fs.mkdtempSync(path.join(path.dirname(file), ".routing-"));
    const temporary = path.join(directory, "index.md");
    try {
      fs.writeFileSync(temporary, generated, { mode: fs.statSync(file).mode });
      if (fs.readFileSync(file, "utf8") !== current) {
        throw new Error("The routing index changed during generation. Rerun the command.");
      }
      fs.renameSync(temporary, file);
    } finally {
      fs.rmSync(temporary, { force: true });
      fs.rmdirSync(directory);
    }
    console.log("Updated the generated rule table (" + rules.length + " conditional rules).");
  }
}

function runSelect(root, rules, files, commands) {
  const result = selectRules(root, rules, files, commands);
  if (!result.matches.length) {
    console.log("No conditional rule matched the supplied files or command text.");
    console.log("For semantic or intent-level work, consult .ai/rules/01-rule-routing.md.");
  } else {
    console.log("Matched rules:");
    for (const match of result.matches) {
      console.log("- " + match.rule.file);
      for (const reason of match.reasons) console.log("  because: " + reason);
    }
    if (result.includes.length) {
      console.log("Included documents:");
      for (const include of result.includes) console.log("- " + include);
    }
  }
  if (result.notices.length) {
    console.log("Content scan notices:");
    for (const [file, notice] of result.notices) console.log("- " + file + ": " + notice);
  }
}

function main(args) {
  try {
    const parsed = options(args);
    if (parsed.mode === "help") {
      console.log(HELP);
      return;
    }
    const root = fs.realpathSync(ROOT);
    const rules = loadRules(root);
    if (parsed.mode === "index") runIndex(root, rules, parsed.check);
    else runSelect(root, rules, parsed.files, parsed.commands);
  } catch (error) {
    console.error("ERROR: " + error.message);
    if (!args.length) console.error(HELP);
    process.exitCode = 1;
  }
}

const invoked = (() => {
  if (!process.argv[1]) return false;
  try {
    const called = fs.realpathSync(process.argv[1]);
    return process.platform === "win32"
      ? called.toLowerCase() === MODULE_FILE.toLowerCase()
      : called === MODULE_FILE;
  } catch {
    return false;
  }
})();
if (invoked) main(process.argv.slice(2));
