export default {
  extends: ["@commitlint/config-conventional"],
  defaultIgnores: false,
  ignores: [(message) => /^Merge (?:pull request #\d+ from |(?:remote-tracking )?branch(?:es)? |tag )/.test(message)],
  plugins: [{
    rules: {
      "message-width": ({ raw }) => {
        const index = raw.split(/\r?\n/).findIndex((line) => line.length > 72);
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
    // The project limit also covers URLs and email trailers.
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
