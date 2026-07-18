/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jkiss.dbeaver.ext.tarantool.tcs.model.plan;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses DataFusion (TCS) indent-format execution plan text into a tree of
 * {@link TcsPlanNode}s.
 *
 * <p>Indent format (the DataFusion default) encodes the parent/child hierarchy by
 * 2-space indentation. Each node line is {@code OperatorName: key=value, key=[...], ...}
 * (the {@code :} and attributes are optional). For {@code EXPLAIN ANALYZE}, a trailing
 * {@code metrics=[output_rows=..., elapsed_compute=...]} is appended per node and is
 * extracted into the node's metrics map when {@code analyze == true}.</p>
 *
 * <p>This parser is pure (no DBeaver runtime) so it is fully unit-testable.</p>
 */
public final class TcsPlanParser {

    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private TcsPlanParser() {
    }

    @NotNull
    public static List<TcsPlanNode> parse(@Nullable String planText, boolean analyze) {
        List<TcsPlanNode> roots = new ArrayList<>();
        if (planText == null || planText.isEmpty()) {
            return roots;
        }

        // Ancestor chain: indent values and matching nodes.
        List<Integer> indentStack = new ArrayList<>();
        List<TcsPlanNode> nodeStack = new ArrayList<>();
        int[] anonSeq = {0};

        for (String rawLine : planText.split("\n")) {
            if (rawLine.trim().isEmpty()) {
                continue;
            }
            int indent = leadingSpaces(rawLine);
            String line = rawLine.substring(indent);

            // EXPLAIN ANALYZE appends a trailing ", metrics=[...]" to every node
            // line -- including nodes that have no other attributes (and thus no
            // ':'). Extract it from the whole line first so it is parsed into the
            // metrics map and not lumped into the node type.
            Map<String, String> metrics = new LinkedHashMap<>();
            String lineForParse = line;
            if (analyze) {
                int mi = line.indexOf("metrics=[");
                if (mi >= 0) {
                    int contentStart = mi + "metrics=[".length();
                    int depth = 1;
                    int end = contentStart;
                    while (end < line.length() && depth > 0) {
                        char ch = line.charAt(end);
                        if (ch == '[') {
                            depth++;
                        } else if (ch == ']') {
                            depth--;
                            if (depth == 0) {
                                break;
                            }
                        }
                        end++;
                    }
                    parseMetrics(line.substring(contentStart, end), metrics);
                    // Strip ", metrics=[...]" (and the preceding comma/space) from the line.
                    int cut = mi;
                    while (cut > 0 && (line.charAt(cut - 1) == ',' || line.charAt(cut - 1) == ' ')) {
                        cut--;
                    }
                    int after = Math.min(end + 1, line.length());
                    lineForParse = line.substring(0, cut) + line.substring(after);
                }
            }

            String nodeType;
            String attrText;
            int colon = lineForParse.indexOf(':');
            if (colon < 0) {
                nodeType = lineForParse.trim();
                attrText = "";
            } else {
                nodeType = lineForParse.substring(0, colon).trim();
                attrText = lineForParse.substring(colon + 1).trim();
            }

            Map<String, String> attrs = new LinkedHashMap<>();
            parseAttributes(attrText, attrs, metrics, analyze, anonSeq);

            // Resolve parent: pop stack while top indent >= this indent.
            while (!indentStack.isEmpty() && indentStack.get(indentStack.size() - 1) >= indent) {
                indentStack.remove(indentStack.size() - 1);
                nodeStack.remove(nodeStack.size() - 1);
            }
            TcsPlanNode parent = nodeStack.isEmpty() ? null : nodeStack.get(nodeStack.size() - 1);

            TcsPlanNode node = new TcsPlanNode(null, parent, indent, nodeType, attrs, metrics);
            if (parent == null) {
                roots.add(node);
            }
            indentStack.add(indent);
            nodeStack.add(node);
        }
        return roots;
    }

    private static int leadingSpaces(@NotNull String s) {
        int n = 0;
        while (n < s.length() && s.charAt(n) == ' ') {
            n++;
        }
        return n;
    }

    private static void parseAttributes(
            @NotNull String attrText,
            @NotNull Map<String, String> attrs,
            @NotNull Map<String, String> metrics,
            boolean analyze,
            @NotNull int[] anonSeq
    ) {
        if (attrText.isEmpty()) {
            return;
        }
        for (String token : splitTopLevel(attrText, ',')) {
            token = token.trim();
            if (token.isEmpty()) {
                continue;
            }
            int eq = token.indexOf('=');
            if (eq > 0) {
                String key = token.substring(0, eq).trim();
                if (KEY_PATTERN.matcher(key).matches()) {
                    String value = token.substring(eq + 1).trim();
                    if (analyze && key.equals("metrics")) {
                        parseMetrics(value, metrics);
                    } else {
                        attrs.put(key, value);
                    }
                    continue;
                }
            }
            // Positional/anonymous token (e.g. "foo@2 >= 14" in "FilterExec: foo@2 >= 14, ...").
            attrs.put("arg" + (++anonSeq[0]), token);
        }
    }

    private static void parseMetrics(@NotNull String value, @NotNull Map<String, String> metrics) {
        // value is like "[output_rows=1, elapsed_compute=123.456µs]"
        String inner = value;
        if (inner.startsWith("[")) {
            inner = inner.substring(1);
        }
        if (inner.endsWith("]")) {
            inner = inner.substring(0, inner.length() - 1);
        }
        for (String token : splitTopLevel(inner, ',')) {
            token = token.trim();
            if (token.isEmpty()) {
                continue;
            }
            // VERBOSE ("Plan with Full Metrics") adds {partition=0,...} to keys,
            // e.g. output_rows{partition=0}=2. The {...} contains '=' and ','
            // which break key=value parsing. Strip the entire {...} before
            // finding the '=' separator: output_rows{partition=0}=2 → output_rows=2.
            int braceStart = token.indexOf('{');
            if (braceStart > 0) {
                int braceEnd = token.indexOf('}', braceStart);
                if (braceEnd > 0) {
                    token = token.substring(0, braceStart) + token.substring(braceEnd + 1);
                }
            }
            int eq = token.indexOf('=');
            if (eq > 0) {
                metrics.put(token.substring(0, eq).trim(), token.substring(eq + 1).trim());
            }
        }
    }

    /** Split on {@code sep} only at bracket depth 0 (brackets = {@code [ ] ( ) { }}). */
    @NotNull
    private static List<String> splitTopLevel(@NotNull String s, char sep) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[' || c == '(' || c == '{') {
                depth++;
            } else if (c == ']' || c == ')' || c == '}') {
                if (depth > 0) {
                    depth--;
                }
            }
            if (c == sep && depth == 0) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());
        return parts;
    }
}
