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

import org.eclipse.jface.dialogs.MessageDialog;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.ext.tarantool.tcs.model.TcsDataSource;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.exec.plan.DBCPlan;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanStyle;
import org.jkiss.dbeaver.model.exec.plan.DBCQueryPlanner;
import org.jkiss.dbeaver.model.exec.plan.DBCQueryPlannerConfiguration;
import org.jkiss.dbeaver.ui.UITask;
import org.jkiss.dbeaver.ui.UIUtils;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DBeaver query planner for TCS. Runs {@code EXPLAIN [ANALYZE] <query>} and returns
 * the parsed plan tree. The ANALYZE/VERBOSE flags are taken from the configurator
 * ({@link org.jkiss.dbeaver.ext.tarantool.tcs.ui.config.TcsExplainPlanConfigurator}).
 *
 * <p>Because {@code EXPLAIN ANALYZE} actually executes the query, a confirmation dialog
 * is shown when ANALYZE is requested for a write statement; on decline, plain
 * {@code EXPLAIN} is run instead.</p>
 */
public class TcsQueryPlanner implements DBCQueryPlanner {

    public static final String PARAM_ANALYZE = "ANALYZE";
    public static final String PARAM_VERBOSE = "VERBOSE";

    private static final Set<String> WRITE_KEYWORDS = Set.of(
            "INSERT", "UPDATE", "DELETE", "TRUNCATE", "MERGE");

    private final TcsDataSource dataSource;

    public TcsQueryPlanner(@NotNull TcsDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Nullable
    @Override
    public DBPDataSource getDataSource() {
        return dataSource;
    }

    @NotNull
    @Override
    public DBCPlanStyle getPlanStyle() {
        return DBCPlanStyle.PLAN;
    }

    @NotNull
    @Override
    public DBCPlan planQueryExecution(
            @NotNull DBCSession session,
            @NotNull String query,
            @NotNull DBCQueryPlannerConfiguration configuration
    ) throws DBCException {
        Map<String, Object> params = configuration.getParameters();
        boolean analyze = Boolean.TRUE.equals(params.get(PARAM_ANALYZE));
        boolean verbose = Boolean.TRUE.equals(params.get(PARAM_VERBOSE));

        if (analyze && isWriteQuery(query)) {
            if (!confirmAnalyzeOnWrite()) {
                analyze = false;
                verbose = false;
            }
        }

        TcsExecutionPlan plan = new TcsExecutionPlan(query, analyze, verbose);
        plan.explain(session);
        return plan;
    }

    private boolean isWriteQuery(@NotNull String query) {
        String trimmed = stripLeadingComments(query).trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        String first = trimmed.split("\\s+", 2)[0].toUpperCase(Locale.ROOT);
        return WRITE_KEYWORDS.contains(first);
    }

    @NotNull
    private static String stripLeadingComments(@NotNull String sql) {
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

    private boolean confirmAnalyzeOnWrite() {
        return new UITask<Boolean>() {
            @Override
            protected Boolean runTask() {
                return MessageDialog.openQuestion(
                        UIUtils.getActiveWorkbenchShell(),
                        "EXPLAIN ANALYZE",
                        "ANALYZE will execute this statement and may modify data.\n"
                                + "Flight SQL autocommit means the result cannot be rolled back.\n\nContinue?");
            }
        }.execute();
    }
}
