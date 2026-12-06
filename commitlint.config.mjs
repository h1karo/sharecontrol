import { fromMarkdown } from "mdast-util-from-markdown";
import { decodeString } from "micromark-util-decode-string";

function addLabelWidths(node, body, widths) {
  const text = node.type === "html" ? "" : node.value ?? node.alt ?? "";
  const { start, end } = node.position;
  if (text) {
    const parts = text.split("\n");
    const source = body.slice(start.offset, end.offset).split("\n");
    let offset = 0;
    for (const [i, line] of source.entries()) {
      // Character references can add newlines to the label on one source line.
      const count = node.type === "text" ? decodeString(line).split("\n").length : 1;
      widths[start.line - 1 + i] += parts.slice(offset, offset + count).join("").length;
      offset += count;
    }
  }
  for (const child of node.children ?? []) {
    addLabelWidths(child, body, widths);
  }
}

function measureBodyLinks(node, body, widths) {
  if (node.type === "link" || node.type === "linkReference") {
    const { start, end } = node.position;
    const source = body.slice(start.offset, end.offset).split("\n");
    for (const [i, line] of source.entries()) {
      widths[start.line - 1 + i] -= line.length;
    }
    addLabelWidths(node, body, widths);
    return;
  }
  for (const child of node.children ?? []) {
    measureBodyLinks(child, body, widths);
  }
}

export default {
  extends: ["@commitlint/config-conventional"],
  defaultIgnores: false,
  ignores: [
    (message) => {
      const header = message.split(/\r?\n/, 1)[0];
      return /^Merge (?:pull request #\d+ from |(?:remote-tracking )?branch(?:es)? |tags? |commits? )\S/.test(header) ||
        /^Merge \S+ into \S+$/.test(header);
    },
  ],
  plugins: [{
    rules: {
      "message-width": ({ raw, body }) => {
        const lines = raw.split(/\r?\n/);
        const widths = lines.map((line) => line.length);
        if (body) {
          const bodyLines = body.split("\n");
          const bodyWidths = bodyLines.map((line) => line.length);
          measureBodyLinks(fromMarkdown(body), body, bodyWidths);
          // Commitlint can omit lines such as GPG diagnostics from the parsed body.
          let sourceLine = 0;
          for (const [i, line] of bodyLines.entries()) {
            sourceLine = lines.indexOf(line, sourceLine + 1);
            if (sourceLine < 0) break;
            widths[sourceLine] = bodyWidths[i];
          }
        }
        const index = widths.findIndex((width) => width > 72);
        return [index < 0, `line ${index + 1} exceeds 72 characters`];
      },
      "subject-start": ({ subject }) => [
        !subject || /^[a-z]/.test(subject),
        "start the subject with a lowercase English verb",
      ],
      "issue-footer": ({ header, body }) => [
        ![header, body].some((text) => /(?<!\w)(?:[\w.-]+\/[\w.-]+)?#\d+\b/.test(text ?? "")),
        "put GitHub issue references in a footer such as Refs: #42",
      ],
    },
  }],
  rules: {
    // message-width checks all three sections and reports the source line.
    "header-max-length": [0],
    "body-max-line-length": [0],
    "footer-max-line-length": [0],
    "message-width": [2, "always"],
    "body-leading-blank": [2, "always"],
    "footer-leading-blank": [2, "always"],
    "scope-case": [2, "always", "lower-case"],
    "subject-case": [0],
    "subject-start": [2, "always"],
    "issue-footer": [2, "always"],
  },
};
