import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { hasMarkdownFragment } from "./markdown.mjs";

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const sourceScript = path.join(projectRoot, ".ai", "tools", "routing.mjs");
const startMarker = "<!-- BEGIN GENERATED RULES -->";
const endMarker = "<!-- END GENERATED RULES -->";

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

function makeCheckout(t, siblingLayout = false) {
  assert.ok(fs.existsSync(sourceScript), `routing CLI is missing: ${sourceScript}`);
  const base = fs.mkdtempSync(path.join(os.tmpdir(), "sharecontrol-routing-test-"));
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

function put(root, relative, content = "") {
  const target = path.join(root, ...relative.split(/[\\/]/));
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.writeFileSync(target, content, "utf8");
  return target;
}

function rule({
  title = "Fixture rule",
  routing = "Fixture routing intent",
  scope = {},
  includes = [],
  extra = {},
}) {
  const metadata = { routing, scope, includes, ...extra };
  return `---\n${JSON.stringify(metadata)}\n---\n# ${title}\n\nFixture rule body.\n`;
}

function run(root, ...args) {
  const script = path.join(root, ".ai", "tools", "routing.mjs");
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

function runProject(...args) {
  const result = spawnSync(process.execPath, [sourceScript, ...args], {
    cwd: os.tmpdir(),
    encoding: "utf8",
    windowsHide: true,
  });
  if (result.error) throw result.error;
  return { status: result.status, output: `${result.stdout ?? ""}${result.stderr ?? ""}` };
}

function runCheck(root) {
  const result = spawnSync(process.execPath, [path.join(root, ".ai", "tools", "check.mjs")], {
    cwd: os.tmpdir(),
    encoding: "utf8",
    windowsHide: true,
  });
  if (result.error) throw result.error;
  return { status: result.status, output: `${result.stdout ?? ""}${result.stderr ?? ""}` };
}

function makeCheckFixture(t) {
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
    "",
  ].join("\n"));
  put(root, "docs/development/kotlin.md", "# Kotlin\n");
  put(root, "docs/development/testing.md", "# Testing\n");
  put(root, "docs/release/criteria.md", "# Release criteria\n");
  fs.mkdirSync(path.join(root, ".ai", "skills"), { recursive: true });
  fs.symlinkSync(".ai", path.join(root, ".agents"), "dir");
  return root;
}

function putSkill(root, frontmatter) {
  return put(root, ".ai/skills/fixture/SKILL.md", `---\n${frontmatter}\n---\n# Fixture skill\n`);
}

function generateSkillFixtureIndex(root) {
  put(root, ".ai/rules/01-rule-routing.md", [
    "# Routing",
    "",
    startMarker,
    "",
    endMarker,
    "",
    "## Skills",
    "[Fixture skill](../skills/fixture/SKILL.md)",
    "",
  ].join("\n"));
  const result = run(root, "index");
  assert.equal(result.status, 0, result.output);
}

function rulePath(filename) {
  return `.ai/rules/${filename}`;
}

function matchedRuleNames(output) {
  return [...output.matchAll(/^- \.ai\/rules\/([^/\r\n]+)$/gm)].map(([, name]) => name);
}

function count(text, needle) {
  return text.split(needle).length - 1;
}

function makeIndex(root, body = "stale generated content") {
  return put(root, ".ai/rules/01-rule-routing.md", [
    "# Fixture routing index",
    "",
    "Manual introduction.",
    "",
    startMarker,
    body,
    endMarker,
    "",
    "## Skills",
    "Manual skills link: [fixture skill](../skills/fixture/SKILL.md).",
    "",
  ].join("\n"));
}

function generatedBlock(markdown) {
  const start = markdown.indexOf(startMarker);
  const end = markdown.indexOf(endMarker);
  assert.ok(start >= 0 && end > start, "generated index markers are missing or out of order");
  return markdown.slice(start + startMarker.length, end);
}

test("content selectors match JVM tests and exclude unrelated production and Markdown files", (t) => {
  const root = makeCheckout(t);
  put(root, `.ai/rules/02-test-content.md`, rule({
    title: "Time source tests",
    routing: "Tests that depend on a clock",
    scope: {
      contentPaths: ["**/src/{test,integrationTest,serverTest}/**/*.{kt,java}"],
      content: ["\\bClock\\b"],
    },
    includes: ["docs/testing.md#clock-tests"],
  }));
  put(root, "src/test/kotlin/ClockRuleTest.kt", "class ClockRuleTest { val source = Clock.systemUTC() }\n");
  put(root, "modules/core/src/test/java/ClockRuleTest.java", "class ClockRuleTest { Clock clock; }\n");
  put(root, "src/test/java/PlainJavaTest.java", "class PlainJavaTest { int value = 1; }\n");
  put(root, "src/main/kotlin/ClockService.kt", "class ClockService(val clock: Clock)\n");
  put(root, "docs/testing.md", "# Clock tests\n\nA plain Markdown reference to Clock.\n");
  put(root, "notes/unrelated.txt", "Clock appears here too.\n");

  for (const file of [
    "src/test/kotlin/ClockRuleTest.kt",
    "modules/core/src/test/java/ClockRuleTest.java",
  ]) {
    const result = run(root, "select", "--file", file);
    assert.equal(result.status, 0, result.output);
    assert.ok(result.output.includes(rulePath("02-test-content.md")), result.output);
    assert.ok(result.output.includes("Clock"), result.output);
    assert.ok(result.output.includes("docs/testing.md#clock-tests"), result.output);
  }

  for (const file of ["src/test/java/PlainJavaTest.java", "src/main/kotlin/ClockService.kt", "notes/unrelated.txt", "docs/testing.md"]) {
    const result = run(root, "select", "--file", file);
    assert.equal(result.status, 0, result.output);
    assert.ok(!result.output.includes(rulePath("02-test-content.md")), result.output);
  }
});

test("content is matched per input file instead of across separate files", (t) => {
  const root = makeCheckout(t);
  put(root, ".ai/rules/02-independent-content.md", rule({
    scope: { contentPaths: ["docs/**/*.txt"], content: ["Alpha\\s+Beta"] },
  }));
  put(root, "docs/first.txt", "Alpha\n");
  put(root, "docs/second.txt", "Beta\n");
  put(root, "docs/both.txt", "Alpha\nBeta\n");

  const separate = run(root, "select", "--file", "docs/first.txt", "--file", "docs/second.txt");
  assert.equal(separate.status, 0, separate.output);
  assert.ok(!separate.output.includes(rulePath("02-independent-content.md")), separate.output);

  const together = run(root, "select", "--file", "docs/both.txt");
  assert.equal(together.status, 0, together.output);
  assert.ok(together.output.includes(rulePath("02-independent-content.md")), together.output);
});

test("project routes cover the planned Gradle release and design documents", () => {
  const plugin = runProject("select", "--file", "platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/ShareControlPlugin.kt");
  assert.equal(plugin.status, 0, plugin.output);
  assert.ok(plugin.output.includes(rulePath("34-runtime-and-updates.md")), plugin.output);
  assert.ok(plugin.output.includes(rulePath("30-kotlin-and-modules.md")), plugin.output);

  const buildScript = runProject("select", "--file", "build.gradle.kts");
  assert.equal(buildScript.status, 0, buildScript.output);
  for (const name of ["20-build-and-release.md", "30-kotlin-and-modules.md"]) {
    assert.ok(buildScript.output.includes(rulePath(name)), buildScript.output);
  }

  const roadmap = runProject("select", "--file", "ROADMAP.md");
  assert.equal(roadmap.status, 0, roadmap.output);
  for (const name of ["20-build-and-release.md", "40-testing-and-review.md", "60-change-workflow.md"]) {
    assert.ok(roadmap.output.includes(rulePath(name)), roadmap.output);
  }

  const architecture = runProject("select", "--file", "docs/architecture/README.md");
  assert.equal(architecture.status, 0, architecture.output);
  assert.ok(architecture.output.includes(rulePath("30-kotlin-and-modules.md")), architecture.output);

  const spec = runProject("select", "--file", "docs/specs/container-access.md");
  assert.equal(spec.status, 0, spec.output);
  assert.ok(spec.output.includes(rulePath("10-product-specifications.md")), spec.output);

  const hook = runProject("select", "--file", "scripts/hooks/post-checkout");
  assert.equal(hook.status, 0, hook.output);
  assert.ok(hook.output.includes(rulePath("61-vcs.md")), hook.output);
  assert.ok(!hook.output.includes(rulePath("10-product-specifications.md")), hook.output);

  const criteria = runProject("select", "--file", "docs/release/criteria.md");
  assert.equal(criteria.status, 0, criteria.output);
  assert.ok(criteria.output.includes(rulePath("40-testing-and-review.md")), criteria.output);
  assert.ok(criteria.output.includes(rulePath("60-change-workflow.md")), criteria.output);

  for (const command of [".\\gradlew.bat :core:check", "./gradlew :paper:serverTest"]) {
    const result = runProject("select", "--command", command);
    assert.equal(result.status, 0, result.output);
    assert.ok(result.output.includes(rulePath("20-build-and-release.md")), result.output);
    assert.ok(result.output.includes(rulePath("40-testing-and-review.md")), result.output);
  }

  const packageBuild = runProject("select", "--command", ".\\gradlew.bat :paper:pluginJar");
  assert.equal(packageBuild.status, 0, packageBuild.output);
  assert.deepEqual(matchedRuleNames(packageBuild.output), ["20-build-and-release.md"], packageBuild.output);
});

test("rule includes validate decoded headings and report the offending file and field", (t) => {
  const root = makeCheckout(t, true);
  makeIndex(root);
  put(root, "docs/guide.md", "# Setup\n~~~\n## Setup\n~~~\n## Setup\n");
  put(root, ".local/private.md", "# Setup\n");
  put(root, "../outside.md", "# Setup\n");
  fs.symlinkSync("../.local", path.join(root, "docs", "private"), "dir");
  fs.symlinkSync("../..", path.join(root, "docs", "outside"), "dir");

  const writeIncludes = (second) => put(root, ".ai/rules/02-guide.md", rule({
    includes: ["docs/guide.md#setup", second],
  }));
  writeIncludes("docs\\guide.md#%73etup-1");
  const valid = run(root, "index");
  assert.equal(valid.status, 0, valid.output);

  for (const [target, diagnostic] of [
    ["docs/guide.md#setup-2", "include heading fragment"],
    ["docs/guide.md#%zz", "include heading fragment"],
    ["docs/../docs/guide.md", "must be a normalized .md path"],
    [".local/private.md", "points into private .local"],
    ["docs/private/private.md", "resolves to private .local"],
    ["docs/outside/outside.md", "resolves outside the checkout"],
  ]) {
    writeIncludes(target);
    const result = run(root, "index", "--check");
    assert.notEqual(result.status, 0, result.output);
    assert.ok(result.output.includes(".ai/rules/02-guide.md: includes[1]:"), result.output);
    assert.ok(result.output.includes(diagnostic), result.output);
  }
});

test("shared content selectors preserve input order within rules and sort unique notices", (t) => {
  const root = makeCheckout(t);
  const scope = { contentPaths: ["*.txt"], content: ["marker"] };
  for (const name of ["03-second.md", "02-first.md"]) {
    put(root, rulePath(name), rule({ scope }));
  }
  put(root, "z.txt", "marker");
  put(root, "a.txt", "marker");
  put(root, "binary.txt", "\0");
  const result = run(root, "select", "--file", "missing.txt", "--file", "z.txt",
    "--file", "./z.txt", "--file", "binary.txt", "--file", "a.txt");
  assert.equal(result.status, 0, result.output);
  assert.deepEqual(matchedRuleNames(result.output), ["02-first.md", "03-second.md"]);
  const reasons = [...result.output.matchAll(/content in (\S+) matched/g)].map((match) => match[1]);
  assert.deepEqual(reasons, ["z.txt", "a.txt", "z.txt", "a.txt"]);
  assert.deepEqual(result.output.trim().split("Content scan notices:").at(-1).trim().split(/\r?\n/), [
    "- binary.txt: binary content was skipped",
    "- missing.txt: file is missing",
  ]);
});

test("included Markdown fragments stop resolving when their heading is renamed", (t) => {
  const root = makeCheckout(t);
  makeIndex(root, "");
  put(root, "docs/testing.md", "## Reviewing evidence\n\nFixture section.\n");
  put(root, ".ai/rules/02-review-evidence.md", rule({
    routing: "Reviewing test evidence",
    includes: ["docs/testing.md#reviewing-evidence"],
  }));

  const generated = run(root, "index");
  assert.equal(generated.status, 0, generated.output);
  assert.equal(hasMarkdownFragment("## Reviewing evidence\n", "reviewing-evidence"), true);

  put(root, "docs/testing.md", "## Review evidence moved\n\nFixture section.\n");
  const renamed = run(root, "index", "--check");
  assert.notEqual(renamed.status, 0, renamed.output);
  assert.ok(renamed.output.includes("include heading fragment"), renamed.output);
  assert.ok(renamed.output.includes("reviewing-evidence"), renamed.output);
  assert.equal(hasMarkdownFragment("## Review evidence moved\n", "reviewing-evidence"), false);
});

test("Markdown fragments preserve code text and ignore punctuation, fences, and comments", () => {
  const markdown = [
    "## Hello,world with `:core` and **bold**",
    "## Hello — world",
    "",
    "<!-- ## Hidden section -->",
    "",
    "```md",
    "## Fenced section",
    "```",
    "",
    "## Alpha",
    "## Alpha",
    "## Alpha-1",
  ].join("\n");
  assert.equal(hasMarkdownFragment(markdown, "helloworld-with-core-and-bold"), true);
  assert.equal(hasMarkdownFragment(markdown, "hello--world"), true);
  assert.equal(hasMarkdownFragment(markdown, "hidden-section"), false);
  assert.equal(hasMarkdownFragment(markdown, "fenced-section"), false);
  assert.equal(hasMarkdownFragment(markdown, "alpha-1"), true);
  assert.equal(hasMarkdownFragment(markdown, "alpha-1-1"), true);
});

test("GitHub fragments preserve the slug for punctuation and inline code in headings", () => {
  const heading = "### `:core` — what is allowed and how game state changes";
  assert.equal(hasMarkdownFragment(heading, "core--what-is-allowed-and-how-game-state-changes"), true);
});

test("the normal checker entry point validates README and ROADMAP links", (t) => {
  const root = makeCheckFixture(t);

  const indexed = run(root, "index");
  assert.equal(indexed.status, 0, indexed.output);
  const baseline = runCheck(root);
  assert.equal(baseline.status, 0, baseline.output);

  put(root, "README.md", "# Installation\n\n[Jump to setup](#setup)\n");
  const renamed = runCheck(root);
  assert.notEqual(renamed.status, 0, renamed.output);
  assert.ok(renamed.output.includes('README.md:3: missing heading fragment "setup"'), renamed.output);

  put(root, "README.md", "# Setup\n\n[Jump to setup](#setup)\n");
  put(root, "ROADMAP.md", "# Release roadmap\n\n[Missing criteria](docs/missing-criteria.md)\n");
  const missingRoadmapTarget = runCheck(root);
  assert.notEqual(missingRoadmapTarget.status, 0, missingRoadmapTarget.output);
  assert.ok(missingRoadmapTarget.output.includes('ROADMAP.md:3: broken relative link: "docs/missing-criteria.md"'), missingRoadmapTarget.output);
});

test("the normal checker rejects public links to private or outside paths", (t) => {
  const root = makeCheckFixture(t);
  const outside = put(root, "../../outside.md", "# Outside checkout\n");
  assert.ok(fs.existsSync(outside));
  put(root, "ROADMAP.md", [
    "# Release roadmap",
    "",
    "[Private reference](.local/reference.md)",
    "[Outside reference](../../outside.md)",
    "",
  ].join("\n"));

  const result = runCheck(root);
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes('ROADMAP.md:3: shared instructions link to a private checkout artifact: ".local/reference.md"'), result.output);
  assert.ok(result.output.includes('ROADMAP.md:4: local link escapes checkout: "../../outside.md"'), result.output);
});

test("the normal checker validates Markdown issue template links", (t) => {
  const root = makeCheckFixture(t);
  put(root, ".github/ISSUE_TEMPLATE/bug-report.md", "[Troubleshooting](docs/missing-guide.md)\n");

  const result = runCheck(root);
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes('.github/ISSUE_TEMPLATE/bug-report.md:1: broken relative link: "docs/missing-guide.md"'), result.output);
});

test("the normal checker entry point rejects malformed skill name and description fields", (t) => {
  const root = makeCheckFixture(t);
  putSkill(root, "name: fixture\ndescription: A valid description");
  generateSkillFixtureIndex(root);
  const baseline = runCheck(root);
  assert.equal(baseline.status, 0, baseline.output);

  const invalid = [
    {
      name: "duplicate name",
      frontmatter: "name: fixture\nname: fixture\ndescription: A valid description",
      expected: "duplicate front matter field: name",
    },
    {
      name: "duplicate quoted key",
      frontmatter: 'name: fixture\n"name": replacement\ndescription: OK',
      expected: "duplicate front matter field: name",
    },
    {
      name: "missing space after the key separator",
      frontmatter: "name: fixture\ndescription:invalid",
      expected: "missing non-empty front matter field: description",
    },
    {
      name: "unsafe separator on a continuation line",
      frontmatter: "name: fixture\ndescription: A first line\n  includes: a mapping marker",
      expected: "unquoted mapping separator",
    },
    {
      name: "duplicate description",
      frontmatter: "name: fixture\ndescription: First description\ndescription: Second description",
      expected: "duplicate front matter field: description",
    },
    {
      name: "unterminated quoted description",
      frontmatter: 'name: fixture\ndescription: "unfinished description',
      expected: "unterminated quoted scalar",
    },
    {
      name: "unquoted colon-space description",
      frontmatter: "name: fixture\ndescription: A description: with a mapping marker",
      expected: "unquoted mapping separator",
    },
    {
      name: "unquoted colon at the scalar end before a comment",
      frontmatter: "name: fixture\ndescription: Ends: # trailing comment",
      expected: "unquoted mapping separator",
    },
    {
      name: "unquoted colon at the scalar end",
      frontmatter: "name: fixture\ndescription: Ends: ",
      expected: "unquoted mapping separator",
    },
    {
      name: "unterminated multiline quote stops at the next top-level field",
      frontmatter: 'name: fixture\ndescription: "first line\nlicense: MIT',
      expected: "unterminated quoted scalar",
    },
  ];
  const results = invalid.map((scenario) => {
    putSkill(root, scenario.frontmatter);
    return { ...scenario, result: runCheck(root) };
  });

  assert.deepEqual(
    results.filter(({ result }) => result.status === 0).map(({ name }) => name),
    [],
    "check.mjs must reject every malformed field through its ordinary entry point",
  );
  for (const { name, expected, result } of results) {
    assert.ok(result.output.includes(expected), `${name}: expected ${expected}\n${result.output}`);
  }
});

test("the normal checker entry point preserves supported skill scalar forms and optional metadata", (t) => {
  const root = makeCheckFixture(t);
  putSkill(root, "name: fixture\ndescription: A valid description");
  generateSkillFixtureIndex(root);
  const valid = [
    `"name": fixture\n'description': A plain description\n  on two lines`,
    String.raw`name: fixture # trailing key comment
description: https://example.test/path#section # trailing value comment
license: MIT
metadata:
  category: maintenance`,
    String.raw`name: fixture
description: "A quoted: colon, escaped \"quote\", and \\ path # inside quotes" # trailing comment
optional: {status: stable}`,
    String.raw`name: fixture
description: 'A quoted: colon and doubled ''quote'''`,
    String.raw`name: fixture
description: "A multiline
  quoted description with: colon and escaped \"quote\""
license: MIT`,
    String.raw`name: fixture
description: >-
  A folded value containing: a mapping marker
  and the text "name: ignored duplicate"`,
    String.raw`name: fixture
description: |-
  A literal value containing: a mapping marker
  and the text "description: ignored duplicate"`,
  ];

  for (const frontmatter of valid) {
    putSkill(root, frontmatter);
    const result = runCheck(root);
    assert.equal(result.status, 0, result.output);
  }
});

test("path-only selectors accept new paths and normalize Windows separators", (t) => {
  const root = makeCheckout(t);
  put(root, ".ai/rules/02-new-java-path.md", rule({
    routing: "Java source changes",
    scope: { paths: ["new/module/Added.java"] },
  }));
  assert.ok(!fs.existsSync(path.join(root, "new", "module", "Added.java")));

  const result = run(root, "select", "--file", "new\\module\\Added.java");
  assert.equal(result.status, 0, result.output);
  assert.ok(result.output.includes(rulePath("02-new-java-path.md")), result.output);
  assert.ok(result.output.includes("new/module/Added.java"), result.output);
});

test("command selectors work alone, join path selectors once, and do not execute input", (t) => {
  const root = makeCheckout(t);
  const marker = path.join(root, "command-side-effect.flag").replace(/\\/g, "/");
  const sentinel = "ROUTING_TEST_MUST_NOT_EXECUTE_9137";
  const secondSentinel = "ROUTING_SECOND_COMMAND_9138";
  const command = `node -e "require('node:fs').writeFileSync('${marker}', '${sentinel}')"`;
  put(root, ".ai/rules/02-command-only.md", rule({
    routing: "Commands that mention the sentinel",
    scope: { commands: [sentinel] },
  }));
  put(root, ".ai/rules/03-union.md", rule({
    routing: "One route can match both inputs",
    scope: { paths: ["new/Touchpoint.java"], commands: [sentinel] },
    includes: ["docs/shared.md#shared-heading"],
  }));
  put(root, ".ai/rules/04-second-command.md", rule({
    routing: "A second command can select another rule",
    scope: { commands: [secondSentinel] },
  }));
  put(root, "docs/shared.md", "# Shared heading\n\nIncluded fixture content.\n");

  const commandOnly = run(root, "select", "--command", secondSentinel, "--command", command);
  assert.equal(commandOnly.status, 0, commandOnly.output);
  assert.ok(commandOnly.output.includes(rulePath("02-command-only.md")), commandOnly.output);
  assert.ok(commandOnly.output.includes(rulePath("04-second-command.md")), commandOnly.output);
  assert.ok(commandOnly.output.includes(sentinel), commandOnly.output);
  assert.ok(commandOnly.output.includes(secondSentinel), commandOnly.output);
  assert.ok(!fs.existsSync(marker), "the selector executed the supplied command");

  const combined = run(root, "select", "--file", "new\\Touchpoint.java", "--command", command);
  assert.equal(combined.status, 0, combined.output);
  assert.equal(count(combined.output, rulePath("03-union.md")), 1, combined.output);
  assert.ok(combined.output.includes(sentinel), combined.output);
  assert.ok(combined.output.includes("new/Touchpoint.java"), combined.output);
  assert.ok(combined.output.includes("docs/shared.md#shared-heading"), combined.output);
  assert.ok(!fs.existsSync(marker), "the selector executed the supplied command");
});

test("index detects drift, regenerates from H1 titles, and preserves manual sections", (t) => {
  const root = makeCheckout(t);
  const indexFile = makeIndex(root);
  put(root, ".ai/rules/00-governance.md", "# Excluded governance\n");
  put(root, ".ai/rules/02-alpha.md", rule({
    title: "Alpha H1 title",
    routing: "Alpha routing intent",
    scope: { paths: ["src/alpha/**"] },
  }));
  put(root, ".ai/rules/03-zeta.md", rule({
    title: "Zeta H1 title",
    routing: "Zeta routing intent",
  }));
  put(root, ".ai/rules/99-ignore.txt", "---\n{}\n---\n# Not Markdown\n");

  const before = fs.readFileSync(indexFile, "utf8");
  const checkDrift = run(root, "index", "--check");
  assert.notEqual(checkDrift.status, 0, checkDrift.output);
  assert.equal(fs.readFileSync(indexFile, "utf8"), before, "--check must not rewrite the index");

  const generated = run(root, "index");
  assert.equal(generated.status, 0, generated.output);
  const after = fs.readFileSync(indexFile, "utf8");
  const block = generatedBlock(after);
  assert.equal(count(after, startMarker), 1);
  assert.equal(count(after, endMarker), 1);
  assert.ok(after.split(/\r?\n/).includes(startMarker));
  assert.ok(after.split(/\r?\n/).includes(endMarker));
  assert.ok(block.includes("Alpha H1 title"), block);
  assert.ok(block.includes("02-alpha.md"), block);
  assert.ok(block.includes("Zeta H1 title"), block);
  assert.ok(!block.includes("Excluded governance") && !block.includes("99-ignore.txt"), block);
  assert.ok(after.startsWith("# Fixture routing index\n\nManual introduction.\n"));
  assert.ok(after.endsWith("## Skills\nManual skills link: [fixture skill](../skills/fixture/SKILL.md).\n"));

  const checkClean = run(root, "index", "--check");
  assert.equal(checkClean.status, 0, checkClean.output);
  const secondGeneration = run(root, "index");
  assert.equal(secondGeneration.status, 0, secondGeneration.output);
  assert.equal(fs.readFileSync(indexFile, "utf8"), after, "index generation should be idempotent");
});

test("index reports an unknown metadata key", (t) => {
  const root = makeCheckout(t);
  makeIndex(root, "");
  put(root, ".ai/rules/02-unknown.md", rule({
    extra: { mystery: true },
  }));
  const result = run(root, "index", "--check");
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes("02-unknown.md"), result.output);
  assert.ok(result.output.toLowerCase().includes("mystery"), result.output);
});

test("index reports an invalid content regular expression", (t) => {
  const root = makeCheckout(t);
  makeIndex(root, "");
  put(root, ".ai/rules/02-invalid-regex.md", rule({
    scope: { contentPaths: ["docs/**/*.md"], content: ["["] },
  }));
  const result = run(root, "index", "--check");
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes("02-invalid-regex.md"), result.output);
  assert.ok(result.output.includes("["), result.output);
});

test("index reports a missing include target", (t) => {
  const root = makeCheckout(t);
  makeIndex(root, "");
  put(root, ".ai/rules/02-missing-include.md", rule({
    routing: "Rule with an unresolved include",
    includes: ["docs/missing.md#required-section"],
  }));

  const result = run(root, "index", "--check");
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes("02-missing-include.md"), result.output);
  assert.ok(result.output.includes("includes[0]"), result.output);
  assert.ok(result.output.includes("docs/missing.md#required-section"), result.output);
  assert.ok(!fs.existsSync(path.join(root, "docs", "missing.md")));
});
