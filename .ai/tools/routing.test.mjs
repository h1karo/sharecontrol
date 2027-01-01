import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { hasMarkdownFragment } from "./markdown.mjs";
import { validateInclude } from "./checkout.mjs";
import { endMarker, makeCheckFixture, makeCheckout, put, rule, run, runCheck, runProject, startMarker } from "./fixtures/project.mjs";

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

test("include validation throws the returned error at the first invalid step", (t) => {
  const root = makeCheckout(t);
  const errorFor = (message) => new Error(message);
  assert.throws(() => validateInclude(root, null, errorFor), {
    message: "must be a non-empty repo-relative Markdown path",
  });
  assert.throws(() => validateInclude(root, "missing.md#setup", errorFor), {
    message: 'include target "missing.md#setup" does not exist',
  });
});

test("checker and router report the first invalid include with its file and index", (t) => {
  const root = makeCheckFixture(t);
  put(root, "docs/guide.md", "# Setup\n~~~\n## Setup\n~~~\n## Setup\n");
  put(root, ".local/private.md", "# Setup\n");
  put(root, "../outside.md", "# Setup\n");
  fs.mkdirSync(path.join(root, "docs", "directory.md"));
  fs.symlinkSync("../.local", path.join(root, "docs", "private"), "dir");
  fs.symlinkSync("../..", path.join(root, "docs", "outside"), "dir");

  const writeIncludes = (...targets) => put(root, ".ai/rules/02-guide.md", rule({
    scope: { paths: ["README.md"] },
    includes: ["docs/guide.md#setup", ...targets],
  }));
  const select = () => run(root, "select", "--file", "README.md");
  writeIncludes("docs\\guide.md#%73etup-1");
  const valid = run(root, "index");
  assert.equal(valid.status, 0, valid.output);
  const checked = runCheck(root);
  assert.equal(checked.status, 0, checked.output);
  const selected = select();
  assert.equal(selected.status, 0, selected.output);
  assert.ok(selected.output.includes("docs/guide.md#%73etup-1"), selected.output);

  for (const [target, diagnostic] of [
    ["docs/guide.md#setup-2", 'include heading fragment "setup-2" was not found in "docs/guide.md"'],
    ["docs/guide.md#%zz", 'include heading fragment "%zz" was not found in "docs/guide.md"'],
    ["docs/missing.md#setup", 'include target "docs/missing.md#setup" does not exist'],
    ["docs/directory.md#setup", 'include target "docs/directory.md#setup" is not a regular file'],
    ["docs/../docs/guide.md", 'include target "docs/../docs/guide.md" must be a normalized .md path'],
    [".local/private.md", 'include target ".local/private.md" points into private .local checkout artifacts'],
    ["docs/private/private.md", 'include target "docs/private/private.md" resolves to private .local checkout artifacts'],
    ["docs/outside/outside.md", 'include target "docs/outside/outside.md" resolves outside the checkout'],
  ]) {
    writeIncludes(target, "later.md");
    const expected = ".ai/rules/02-guide.md: includes[1]: " + diagnostic;
    for (const result of [select(), run(root, "index", "--check"), runCheck(root)]) {
      assert.equal(result.status, 1, result.output);
      assert.ok(result.output.includes(expected), result.output);
      assert.ok(!result.output.includes("includes[2]"), result.output);
    }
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
  assert.equal(result.output.trim(), "ERROR: .ai/rules/02-unknown.md: mystery: unknown field");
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
