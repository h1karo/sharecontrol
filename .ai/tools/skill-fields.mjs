const withoutComment = (value) => value.replace(/(?:^|\s)#.*$/, "").trimEnd();

function scalarValue(field, rawValue, continuation, invalid) {
  let value;
  if (/^[|>][+-]?$/.test(withoutComment(rawValue))) {
    value = continuation.join(" ");
  } else if (rawValue.startsWith('"') || rawValue.startsWith("'")) {
    const scalar = [rawValue, ...continuation].join("\n").trimEnd();
    // Double quotes use backslash escapes. Single quotes escape themselves by doubling.
    const quoted = rawValue[0] === '"' ? /^"((?:[^"\\]|\\.)*)"/s : /^'((?:''|[^'])*)'/s;
    const match = scalar.match(quoted);
    if (!match) {
      invalid("unterminated quoted scalar for front matter field: " + field);
      return;
    }
    const [suffix, ...following] = scalar.slice(match[0].length).split("\n");
    if ((suffix.trim() && !/^[ \t]+#/.test(suffix)) || following.some((part) => part && !part.startsWith("#"))) {
      invalid("unexpected text after quoted scalar for front matter field: " + field);
      return;
    }
    value = match[1].replace(/\n/g, " ");
  } else {
    value = [rawValue, ...continuation].map(withoutComment).join(" ").trim();
    if (/:(?:\s|$)/.test(value)) {
      invalid("front matter field " + field + " contains an unquoted mapping separator ':'");
      return;
    }
  }
  return value.trim();
}

/** Report field errors at their source lines while retaining the first definition. */
export function readSkillField(lines, field, report) {
  const pattern = new RegExp(`^(?:${field}|"${field}"|'${field}')\\s*:(?=\\s|$)\\s*(.*)$`);
  const matches = lines.flatMap((line, index) => {
    const match = line.match(pattern);
    return match ? [{ index, rawValue: match[1].trim() }] : [];
  });
  if (matches.length > 1) report(matches[1].index + 2, "duplicate front matter field: " + field);
  if (!matches.length) {
    report(2, "missing non-empty front matter field: " + field);
    return;
  }

  const { index, rawValue } = matches[0];
  const line = index + 2;
  const continuation = [];
  for (let i = index + 1; i < lines.length && /^(?:\s|$)/.test(lines[i]); i += 1) {
    continuation.push(lines[i].trim());
  }

  const value = scalarValue(field, rawValue, continuation, (message) => report(line, message));
  if (value === undefined) return;
  if (!value) {
    report(line, "missing non-empty front matter field: " + field);
    return;
  }
  return { value, line };
}
