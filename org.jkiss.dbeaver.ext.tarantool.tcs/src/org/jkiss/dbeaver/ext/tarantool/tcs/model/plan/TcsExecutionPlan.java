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
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCStatement;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanCostNode;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanNode;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanSourceFormat;
import org.jkiss.dbeaver.model.impl.plan.AbstractExecutionPlan;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TCS execution plan. Runs {@code EXPLAIN [ANALYZE] <query>} as a normal Flight SQL
 * query, reads the two-column {@code (plan_type, plan)} result set, selects the
 * appropriate row, and delegates tree parsing to {@link TcsPlanParser}.
 */
public class TcsExecutionPlan extends AbstractExecutionPlan {

    private static final Log log = Log.getLog(TcsExecutionPlan.class);

    private final String query;
    private final boolean analyze;
    private final boolean verbose;

    private String planText = "";
    private List<? extends DBCPlanNode> rootNodes = new ArrayList<>();

    public TcsExecutionPlan(@NotNull String query, boolean analyze, boolean verbose) {
        this.query = query;
        this.analyze = analyze;
        this.verbose = verbose;
    }

    @NotNull
    @Override
    public String getQueryString() {
        return query;
    }

    @NotNull
    @Override
    public String getPlanQueryString() {
        StringBuilder sb = new StringBuilder("EXPLAIN");
        if (analyze) {
            sb.append(" ANALYZE");
            if (verbose) {
                sb.append(" VERBOSE");
            }
        }
        sb.append(" ").append(query);
        return sb.toString();
    }

    @NotNull
    @Override
    public DBCPlanSourceFormat getPlanSourceDataFormat() {
        return DBCPlanSourceFormat.TEXT;
    }

    @Nullable
    @Override
    public Object getPlanSourceData() {
        return planText;
    }

    @NotNull
    @Override
    public List<? extends DBCPlanNode> getPlanNodes(@NotNull Map<String, Object> options) {
        return rootNodes;
    }

    public void explain(@NotNull DBCSession session) throws DBCException {
        JDBCSession connection = (JDBCSession) session;
        boolean oldAutoCommit = false;
        try {
            oldAutoCommit = connection.getAutoCommit();
            if (oldAutoCommit) {
                connection.setAutoCommit(false);
            }
            Map<String, String> plans = new LinkedHashMap<>();
            try (JDBCStatement stmt = connection.createStatement()) {
                try (JDBCResultSet rs = stmt.executeQuery(getPlanQueryString())) {
                    while (rs.next()) {
                        // Result schema: col 1 = plan_type, col 2 = plan (both strings).
                        String planType = rs.getString(1);
                        String plan = rs.getString(2);
                        if (planType != null && plan != null) {
                            plans.put(planType.trim(), plan);
                        }
                    }
                }
            }
            String selected = selectPlanRow(plans);
            if (selected == null) {
                rootNodes = new ArrayList<>();
                planText = "";
                log.warn("TCS EXPLAIN returned no plan row. Rows: " + plans.keySet());
                return;
            }
            planText = selected;
            rootNodes = TcsPlanParser.parse(selected, analyze);
            if (rootNodes.isEmpty()) {
                // Non-indent output (e.g. server default format changed): degrade
                // gracefully by showing the raw text as a single node's description.
                log.warn("TCS EXPLAIN plan did not parse into a tree; rendering raw text.");
                final String rawText = selected;
                rootNodes = List.of(new TcsPlanNode(
                        session.getDataSource(), null, 0, "Plan",
                        new LinkedHashMap<>(), new LinkedHashMap<>()) {
                    @Nullable
                    @Override
                    public String getNodeDescription() {
                        return rawText;
                    }
                });
            }
        } catch (SQLException e) {
            throw new DBCException(e, session.getExecutionContext());
        } finally {
            // EXPLAIN ANALYZE executes the query; rollback is best-effort over Flight SQL.
            try {
                connection.rollback();
                if (oldAutoCommit) {
                    connection.setAutoCommit(true);
                }
            } catch (SQLException e) {
                log.error("Error rolling back TCS EXPLAIN session", e);
            }
        }
    }

    @Nullable
    private String selectPlanRow(@NotNull Map<String, String> plans) {
        if (analyze) {
            String full = plans.get("Plan with Full Metrics");
            if (full != null) {
                return full;
            }
            return plans.get("Plan with Metrics");
        }
        String physical = plans.get("physical_plan");
        if (physical != null) {
            return physical;
        }
        String logical = plans.get("logical_plan");
        if (logical != null) {
            return logical;
        }
        // Fall back to the last row.
        String last = null;
        for (String v : plans.values()) {
            last = v;
        }
        return last;
    }

    @Nullable
    @Override
    public Object getPlanFeature(@NotNull String feature) {
        // DataFusion EXPLAIN ANALYZE emits elapsed_compute in microseconds;
        // override the default "ms" so the plan viewer shows the correct unit.
        if (DBCPlanCostNode.PLAN_DURATION_MEASURE.equals(feature)) {
            return "µs";
        }
        return super.getPlanFeature(feature);
    }
}
