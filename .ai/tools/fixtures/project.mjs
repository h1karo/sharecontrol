import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../..");
const sourceScript = path.join(projectRoot, ".ai", "tools", "routing.mjs");
export const startMarker = "<!-- BEGIN GENERATED RULES -->";
export const endMarker = "<!-- END GENERATED RULES -->";

function ensureInside(parent, target) {
  const relative = path.relative(parent, target);
  assert.notEqual(relative, "", "refusing to remove the temporary directory itself");
  assert.notEqual(relative, "..", "temporary fixture escaped its parent");
  assert.ok(!relative.startsWith(`..${path.sep}`) && !path.isAbsolute(relative), "temporary fixture escaped its parent");
}

function fixtureCleanup(root) {
  const tempRoot = fs.realpathSync(os.tmpdir());
  const realRoot = fs.realpathSync(root);
  ensureInside(tempRoot, realRoot);
  fs.rmSync(realRoot, { recursive: true, force: true });
}

export function makeCheckout(t, siblingLayout = false) {
  assert.ok(fs.existsSync(sourceScript), `routing CLI is missing: ${sourceScript}`);
  const base = fs.mkdtempSync(path.join(os.tmpdir(), "sharecontrol-tools-test-"));
  const root = siblingLayout ? path.join(base, "Plugins", "sharecontrol") : base;
  t.after(() => fixtureCleanup(base));
  const script = path.join(root, ".ai", "tools", "routing.mjs");
  fs.mkdirSync(path.dirname(script), { recursive: true });
  fs.mkdirSync(path.join(root, ".ai", "rules"), { recursive: true });
  for (const name of fs.readdirSync(path.dirname(sourceScript))) {
    if (name.endsWith(".mjs") && !name.endsWith(".test.mjs")) {
      fs.copyFileSync(path.join(path.dirname(sourceScript), name), path.join(path.dirname(script), name));
    }
  }
  return root;
}

export function put(root, relative, content = "") {
  const target = path.join(root, ...relative.split(/[\\/]/));
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.writeFileSync(target, content, "utf8");
  return target;
}

export function rule({
  title = "Fixture rule",
  routing = "Fixture routing intent",
  scope = {},
  includes = [],
  extra = {},
}) {
  const metadata = { routing, scope, includes, ...extra };
  return `---\n${JSON.stringify(metadata)}\n---\n# ${title}\n\nFixture rule body.\n`;
}

export function run(root, ...args) {
  return runTool(root, "routing.mjs", ...args);
}

function runTool(root, name, ...args) {
  const script = path.join(root, ".ai", "tools", name);
  const result = spawnSync(process.execPath, [script, ...args], {
    cwd: os.tmpdir(),
    encoding: "utf8",
    windowsHide: true,
  });
  if (result.error) throw result.error;
  return {
    status: result.status,
    output: `${result.stdout ?? ""}${result.stderr ?? ""}`,
  };
}

export function runProject(...args) {
  return run(projectRoot, ...args);
}

export function runCheck(root) {
  return runTool(root, "check.mjs");
}

export function makeCheckFixture(t, skills = []) {
  const root = makeCheckout(t, true);
  put(root, "AGENTS.md", "# Fixture instructions\n");
  put(root, "README.md", "# Setup\n\n[Jump to setup](#setup)\n");
  put(root, "ROADMAP.md", "# Release roadmap\n\n[First release criteria](docs/release/criteria.md)\n");
  put(root, ".ai/metadata/10-project.md", "# Project\n");
  put(root, ".ai/rules/00-governance.md", "# Governance\n");
  put(root, ".ai/rules/01-rule-routing.md", [
    "# Routing",
    "",
    startMarker,
    "stale",
    endMarker,
    ...skills,
    "",
  ].join("\n"));
  put(root, "docs/development/kotlin.md", "# Kotlin\n");
  put(root, "docs/development/testing.md", "# Testing\n");
  put(root, "docs/release/criteria.md", "# Release criteria\n");
  fs.mkdirSync(path.join(root, ".ai", "skills"), { recursive: true });
  fs.symlinkSync(".ai", path.join(root, ".agents"), "dir");
  return root;
}

export function putSkill(root, frontmatter) {
  return put(root, ".ai/skills/fixture/SKILL.md", `---\n${frontmatter}\n---\n# Fixture skill\n`);
}

export function makeSkillFixture(t) {
  const root = makeCheckFixture(t, ["", "## Skills", "[Fixture skill](../skills/fixture/SKILL.md)"]);
  putSkill(root, "name: fixture\ndescription: A valid description");
  const indexed = run(root, "index");
  assert.equal(indexed.status, 0, indexed.output);
  return root;
}
