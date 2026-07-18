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

import java.util.Locale;
import java.util.Set;

/**
 * Pure SQL classification helpers (no DBeaver runtime) so they can be unit-tested
 * in isolation. Used by {@link TcsQueryPlanner} to decide whether
 * {@code EXPLAIN ANALYZE} would execute a mutating statement.
 */
public final class TcsSql {

    private static final Set<String> WRITE_KEYWORDS = Set.of(
            "INSERT", "UPDATE", "DELETE", "TRUNCATE", "MERGE",
            "CREATE", "ALTER", "DROP");

    private TcsSql() {
    }

    /**
     * Returns {@code true} if the statement mutates data.
     *
     * <p>The leading statement keyword (after comments, whitespace and parentheses)
     * is checked against the write keywords. For a CTE ({@code WITH ... AS (...)
     * <main>}), the check is applied to the main statement that follows the CTE
     * definitions, so {@code WITH x AS (SELECT 1) INSERT INTO t ...} is detected as
     * a write while {@code WITH x AS (SELECT 1) SELECT * FROM x} is not.</p>
     */
    public static boolean isWriteQuery(String query) {
        if (query == null) {
            return false;
        }
        String s = stripLeadingComments(query);
        // Skip leading whitespace and parentheses: "(SELECT ...)", "((INSERT ...))".
        int i = 0;
        while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == '(' || s.charAt(i) == ')')) {
            i++;
        }
        if (i >= s.length()) {
            return false;
        }
        s = s.substring(i);
        String first = firstWord(s);
        if (isWriteKeyword(first)) {
            return true;
        }
        if ("WITH".equals(first)) {
            return cteMainIsWrite(s);
        }
        return false;
    }

    /**
     * Strips leading SQL line ({@code --}) and block ({@code /* ... * /}) comments.
     * Returns the remainder (possibly empty); never throws on malformed input.
     */
    public static String stripLeadingComments(String sql) {
        if (sql == null) {
            return "";
        }
        String s = sql;
        while (true) {
            s = s.trim();
            if (s.startsWith("--")) {
                int nl = s.indexOf('\n');
                if (nl < 0) {
                    return "";
                }
                s = s.substring(nl + 1);
            } else if (s.startsWith("/*")) {
                int end = s.indexOf("*/");
                if (end < 0) {
                    return "";
                }
                s = s.substring(end + 2);
            } else {
                return s;
            }
        }
    }

    /**
     * Scans the main statement keyword of a CTE: the first top-level (paren-depth 0)
     * keyword that appears once paren depth has returned to 0 after the CTE
     * definitions. Keywords nested inside a CTE definition (depth &gt; 0) are ignored.
     */
    private static boolean cteMainIsWrite(String s) {
        int depth = 0;
        boolean cteClosed = false;
        StringBuilder token = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
                continue;
            }
            if (c == ')') {
                if (depth > 0) {
                    depth--;
                }
                if (depth == 0) {
                    cteClosed = true;
                }
                continue;
            }
            if (depth > 0) {
                continue;
            }
            if (Character.isWhitespace(c)) {
                if (flush(token, cteClosed)) {
                    return true;
                }
            } else {
                token.append(c);
            }
        }
        return flush(token, cteClosed);
    }

    /** Flushes {@code token}: if it is a write keyword and the CTE is closed, signals a match. */
    private static boolean flush(StringBuilder token, boolean cteClosed) {
        if (token.length() == 0) {
            return false;
        }
        boolean match = cteClosed && isWriteKeyword(token.toString());
        token.setLength(0);
        return match;
    }

    private static String firstWord(String s) {
        int n = 0;
        while (n < s.length() && !Character.isWhitespace(s.charAt(n))) {
            n++;
        }
        return s.substring(0, n).toUpperCase(Locale.ROOT);
    }

    private static boolean isWriteKeyword(String word) {
        return word != null && WRITE_KEYWORDS.contains(word.toUpperCase(Locale.ROOT));
    }
}
