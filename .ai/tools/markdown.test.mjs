import assert from "node:assert/strict";
import test from "node:test";
import { hasMarkdownFragment } from "./markdown.mjs";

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
