import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { loadRules, renderIndex } from "./routing.mjs";
import { hasMarkdownFragment, resolveMarkdownTarget } from "./markdown.mjs";

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(scriptDir, "../..");
const rulesDir = path.join(root, ".ai", "rules");
const metadataDir = path.join(root, ".ai", "metadata");
const skillsDir = path.join(root, ".ai", "skills");
const discoveryLink = path.join(root, ".agents");
const requiredFiles = [
  "AGENTS.md",
  "README.md",
  "ROADMAP.md",
  ".ai/metadata/10-project.md",
  ".ai/rules/00-governance.md",
  ".ai/rules/01-rule-routing.md",
  "docs/development/kotlin.md",
  "docs/development/testing.md",
];
const errors = [];
const sourceFiles = new Set();
const linkCache = new Map();
let checkedLinks = 0;

const toDisplayPath = (file) => path.relative(root, file).split(path.sep).join("/") || ".";
const isFile = (file) => {
  try {
    return fs.statSync(file).isFile();
  } catch {
    return false;
  }
};

function addError(file, line, message) {
  const location = line == null ? toDisplayPath(file) : `${toDisplayPath(file)}:${line}`;
  errors.push(`${location}: ${message}`);
}

function markdownFiles(dir) {
  try {
    const files = [];
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const file = path.join(dir, entry.name);
      if (entry.isFile() && entry.name.endsWith(".md")) files.push(file);
      else if (entry.isDirectory()) files.push(...markdownFiles(file));
    }
    return files.sort();
  } catch {
    return [];
  }
}

function readMarkdown(file) {
  try {
    return fs.readFileSync(file, "utf8");
  } catch {
    addError(file, 1, "cannot read Markdown file");
    return "";
  }
}

function stripNonMarkdown(text) {
  return text
    .replace(/^---\r?\n[\s\S]*?\r?\n---(?:\r?\n|$)/, (match) => match.replace(/[^\r\n]/g, ""))
    .replace(/<!--[\s\S]*?-->/g, (match) => match.replace(/[^\r\n]/g, ""))
    .replace(/^\s{0,3}(```+|~~~+)[\s\S]*?^\s{0,3}\1[^\r\n]*$/gm, (match) => match.replace(/[^\r\n]/g, ""))
    .replace(/(`+)[^`\r\n]*?\1/g, "");
}

function markdownLinks(text) {
  const clean = stripNonMarkdown(text);
  const links = [];
  const pattern = /(!?)\[([^\]]*)\]\(([^)\r\n]*)\)/g;
  for (const match of clean.matchAll(pattern)) {
    if (match[1]) continue;
    const before = clean.slice(0, match.index);
    const line = (before.match(/\n/g) ?? []).length + 1;
    let destination = match[3].trim();
    if (destination.startsWith("<")) {
      const end = destination.indexOf(">");
      if (end < 0) {
        links.push({ line, destination, invalid: "unterminated angle-bracket link destination" });
        continue;
      }
      destination = destination.slice(1, end);
    } else {
      destination = destination.split(/\s+/, 1)[0];
    }
    links.push({ line, destination });
  }
  return links;
}

function canonical(file) {
  const resolved = fs.existsSync(file) ? fs.realpathSync(file) : path.resolve(file);
  return process.platform === "win32" ? resolved.toLowerCase() : resolved;
}

function linksFor(file) {
  if (!linkCache.has(file)) linkCache.set(file, markdownLinks(readMarkdown(file)));
  return linkCache.get(file);
}

function isCheckoutArtifact(target) {
  const relative = path.relative(path.join(root, ".local"), target);
  return relative !== ".." && !relative.startsWith(".." + path.sep) && !path.isAbsolute(relative);
}

function isInsideCheckout(target) {
  const relative = path.relative(root, target);
  return relative !== ".." && !relative.startsWith(".." + path.sep) && !path.isAbsolute(relative);
}

function checkLinks(file) {
  for (const link of linksFor(file)) {
    if (link.invalid) {
      addError(file, link.line, link.invalid);
      continue;
    }
    const local = resolveMarkdownTarget(file, link.destination);
    if (!local) continue;
    checkedLinks += 1;
    if (local.invalid) {
      addError(file, link.line, `${local.invalid}: "${link.destination}"`);
    } else if (!isInsideCheckout(local.target)) {
      addError(file, link.line, `local link escapes checkout: "${link.destination}"`);
    } else if (isCheckoutArtifact(local.target)) {
      addError(file, link.line, `shared instructions link to a private checkout artifact: "${link.destination}"`);
    } else if (!fs.existsSync(local.target)) {
      addError(file, link.line, `broken relative link: "${link.destination}"`);
    } else if (local.fragment && isFile(local.target) && /\.md$/i.test(local.target) &&
        !hasMarkdownFragment(readMarkdown(local.target), local.fragment)) {
      addError(file, link.line, `missing heading fragment "${local.fragment}" in "${link.destination}"`);
    }
  }
}

function skillMetadata(file, directoryName) {
  const text = readMarkdown(file);
  const frontmatter = text.match(/^---\s*\r?\n([\s\S]*?)\r?\n---(?:\r?\n|$)/);
  if (!frontmatter) {
    addError(file, 1, "missing YAML front matter");
    return;
  }
  const lines = frontmatter[1].split(/\r?\n/);
  const withoutComment = (value) => value.replace(/(?:^|\s)#.*$/, "").trimEnd();
  const readField = (field) => {
    const pattern = new RegExp(`^(?:${field}|"${field}"|'${field}')\\s*:(?=\\s|$)\\s*(.*)$`);
    const matches = lines.flatMap((line, index) => {
      const match = line.match(pattern);
      return match ? [{ index, rawValue: match[1].trim() }] : [];
    });
    if (matches.length > 1) addError(file, matches[1].index + 2, "duplicate front matter field: " + field);
    if (!matches.length) {
      addError(file, 2, "missing non-empty front matter field: " + field);
      return;
    }

    const { index, rawValue } = matches[0];
    const line = index + 2;
    const continuation = [];
    for (let i = index + 1; i < lines.length && /^(?:\s|$)/.test(lines[i]); i += 1) {
      continuation.push(lines[i].trim());
    }

    let value;
    if (/^[|>][+-]?$/.test(withoutComment(rawValue))) {
      value = continuation.join(" ");
    } else if (rawValue.startsWith('"') || rawValue.startsWith("'")) {
      const scalar = [rawValue, ...continuation].join("\n").trimEnd();
      // Double quotes use backslash escapes. Single quotes escape themselves by doubling.
      const quoted = rawValue[0] === '"' ? /^"((?:[^"\\]|\\.)*)"/s : /^'((?:''|[^'])*)'/s;
      const match = scalar.match(quoted);
      if (!match) {
        addError(file, line, "unterminated quoted scalar for front matter field: " + field);
        return;
      }
      const [suffix, ...following] = scalar.slice(match[0].length).split("\n");
      if ((suffix.trim() && !/^[ \t]+#/.test(suffix)) || following.some((part) => part && !part.startsWith("#"))) {
        addError(file, line, "unexpected text after quoted scalar for front matter field: " + field);
        return;
      }
      value = match[1].replace(/\n/g, " ");
    } else {
      value = [rawValue, ...continuation].map(withoutComment).join(" ").trim();
      if (/:(?:\s|$)/.test(value)) {
        addError(file, line, "front matter field " + field + " contains an unquoted mapping separator ':'");
        return;
      }
    }
    value = value.trim();
    if (!value) {
      addError(file, line, "missing non-empty front matter field: " + field);
      return;
    }
    return { value, line };
  };

  const name = readField("name");
  readField("description");
  if (name && name.value !== directoryName) {
    addError(file, name.line, `skill name "${name.value}" must match directory "${directoryName}"`);
  }
}

for (const relative of requiredFiles) {
  const file = path.join(root, relative);
  if (!isFile(file)) addError(file, null, "required file is missing");
  else sourceFiles.add(file);
}

const metadataFiles = markdownFiles(metadataDir);
const ruleFiles = markdownFiles(rulesDir);
for (const file of [
  ...markdownFiles(path.join(root, ".ai")),
  ...markdownFiles(path.join(root, "docs")),
  ...markdownFiles(path.join(root, ".github", "ISSUE_TEMPLATE")),
  ...metadataFiles,
  ...ruleFiles,
]) sourceFiles.add(file);

const routingFile = path.join(rulesDir, "01-rule-routing.md");
const skillFiles = [];
try {
  const target = fs.readlinkSync(discoveryLink);
  if (path.isAbsolute(target) || path.resolve(root, target) !== path.join(root, ".ai") ||
      canonical(path.join(discoveryLink, "skills")) !== canonical(skillsDir)) {
    addError(discoveryLink, null, "expected a relative directory symlink to .ai for Codex skill discovery");
  }
} catch {
  addError(discoveryLink, null, "missing directory symlink to .ai; check Git symlink support for this checkout");
}
let skillEntries = [];
try {
  skillEntries = fs.readdirSync(skillsDir, { withFileTypes: true });
} catch {
  addError(skillsDir, null, "cannot read canonical project skills directory");
}
for (const entry of skillEntries) {
  if (!entry.isDirectory()) continue;
  const skillFile = path.join(skillsDir, entry.name, "SKILL.md");
  if (!isFile(skillFile)) {
    addError(skillFile, null, "skill directory is missing SKILL.md");
    continue;
  }
  skillFiles.push({ file: skillFile, directoryName: entry.name });
  sourceFiles.add(skillFile);
  for (const file of markdownFiles(path.join(skillsDir, entry.name, "references"))) sourceFiles.add(file);
}

for (const file of sourceFiles) checkLinks(file);

for (const skill of skillFiles) skillMetadata(skill.file, skill.directoryName);

if (isFile(routingFile)) {
  try {
    const current = readMarkdown(routingFile);
    if (renderIndex(current, loadRules(root)) !== current) {
      addError(routingFile, null, "outdated generated rule table; run node .ai/tools/routing.mjs index");
    }
  } catch (error) {
    addError(routingFile, null, error.message);
  }

  const linkedTargets = new Set();
  for (const link of linksFor(routingFile)) {
    if (link.invalid) continue;
    const local = resolveMarkdownTarget(routingFile, link.destination);
    if (local?.target) linkedTargets.add(canonical(local.target));
  }

  for (const ruleFile of ruleFiles) {
    if (["00-governance.md", "01-rule-routing.md"].includes(path.basename(ruleFile))) continue;
    if (!linkedTargets.has(canonical(ruleFile))) {
      addError(routingFile, null, `conditional rule is not linked: "${toDisplayPath(ruleFile)}"`);
    }
  }
  for (const skill of skillFiles) {
    if (!linkedTargets.has(canonical(skill.file))) {
      addError(routingFile, null, `skill is not linked: "${toDisplayPath(skill.file)}"`);
    }
  }
}

if (errors.length) {
  for (const error of errors) console.error(`ERROR ${error}`);
  console.error(`Failed: ${errors.length} issue(s), ${checkedLinks} local link(s) checked.`);
  process.exitCode = 1;
} else {
  console.log(`OK: ${sourceFiles.size} Markdown file(s), ${checkedLinks} local link(s), ${ruleFiles.filter((file) => !["00-governance.md", "01-rule-routing.md"].includes(path.basename(file))).length} conditional rule(s), ${skillFiles.length} skill(s).`);
}
