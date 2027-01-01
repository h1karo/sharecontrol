import assert from "node:assert/strict";
import test from "node:test";
import { makeSkillFixture, putSkill, runCheck } from "./fixtures/project.mjs";

test("the normal checker entry point rejects malformed skill name and description fields", (t) => {
  const root = makeSkillFixture(t);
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
  const root = makeSkillFixture(t);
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
