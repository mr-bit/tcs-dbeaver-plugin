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
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanCostNode;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanNodeKind;
import org.jkiss.dbeaver.model.impl.PropertyDescriptor;
import org.jkiss.dbeaver.model.impl.plan.AbstractExecutionPlanNode;
import org.jkiss.dbeaver.model.meta.Property;
import org.jkiss.dbeaver.model.preferences.DBPPropertyDescriptor;
import org.jkiss.dbeaver.model.preferences.DBPPropertySource;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One node of a parsed DataFusion (TCS) execution plan.
 *
 * <p>Plain {@code EXPLAIN} populates {@link #attributes} only; {@code EXPLAIN ANALYZE}
 * additionally populates {@link #metrics} (e.g. {@code output_rows}, {@code elapsed_compute}),
 * which back the {@link DBCPlanCostNode} accessors.</p>
 *
 * <p>Implements {@link DBPPropertySource} so the plan viewer exposes every parsed
 * attribute (table, index, ranges, ...) as a column (mirrors PostgreSQL's plan node).</p>
 */
public class TcsPlanNode extends AbstractExecutionPlanNode implements DBCPlanCostNode, DBPPropertySource {

    @Nullable
    private final DBPDataSource dataSource;
    @Nullable
    private final TcsPlanNode parent;
    private final List<TcsPlanNode> nested = new ArrayList<>();
    private final int indent;

    @NotNull
    private final String nodeType;
    @Nullable
    private final String entity;
    @NotNull
    private final Map<String, String> attributes;
    @NotNull
    private final Map<String, String> metrics;

    public TcsPlanNode(
            @Nullable DBPDataSource dataSource,
            @Nullable TcsPlanNode parent,
            int indent,
            @NotNull String nodeType,
            @NotNull Map<String, String> attributes,
            @NotNull Map<String, String> metrics
    ) {
        this.dataSource = dataSource;
        this.parent = parent;
        this.indent = indent;
        this.nodeType = nodeType;
        this.attributes = attributes;
        this.metrics = metrics;
        this.entity = firstPresent(attributes, "table", "index", "relation");
        if (parent != null) {
            parent.nested.add(this);
        }
    }

    @Nullable
    private static String firstPresent(@NotNull Map<String, String> attrs, String... keys) {
        for (String key : keys) {
            String v = attrs.get(key);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    @Nullable
    @Override
    public String getNodeName() {
        return entity;
    }

    @Nullable
    @Property(order = 0, viewable = true)
    @Override
    public String getNodeType() {
        return nodeType;
    }

    @Nullable
    @Property(order = 2, viewable = true)
    public String getEntity() {
        return entity;
    }

    @Nullable
    @Property(order = 21, viewable = true)
    public String getActualRows() {
        return metrics.get("output_rows");
    }

    @Nullable
    @Property(order = 22, viewable = true)
    public String getActualDuration() {
        return metrics.get("elapsed_compute");
    }

    @NotNull
    @Override
    public DBCPlanNodeKind getNodeKind() {
        String op = nodeType == null ? "" : nodeType.toLowerCase();
        // Order matters: more-specific kinds first.
        if (op.contains("indexscan") || op.contains("index")) {
            return DBCPlanNodeKind.INDEX_SCAN;
        }
        if (op.contains("join") || op.contains("nestedloop") || op.contains("crossjoin")) {
            return DBCPlanNodeKind.JOIN;
        }
        if (op.contains("filter")) {
            return DBCPlanNodeKind.FILTER;
        }
        if (op.contains("sort")) {
            return DBCPlanNodeKind.SORT;
        }
        if (op.contains("aggregate")) {
            return DBCPlanNodeKind.AGGREGATE;
        }
        if (op.contains("union")) {
            return DBCPlanNodeKind.UNION;
        }
        if (op.contains("hash") && !op.contains("join")) {
            return DBCPlanNodeKind.HASH;
        }
        if (op.contains("datasource") || op.contains("tablescan") || op.contains("values")
                || op.contains("parquet") || op.contains("csv") || op.contains("avro")
                || op.contains("scan")) {
            return DBCPlanNodeKind.TABLE_SCAN;
        }
        if (op.contains("dml") || op.contains("insert") || op.contains("update")
                || op.contains("delete") || op.contains("truncate")) {
            return DBCPlanNodeKind.MODIFY;
        }
        if (op.contains("projection")) {
            return DBCPlanNodeKind.RESULT;
        }
        return DBCPlanNodeKind.DEFAULT;
    }

    @Nullable
    @Override
    public String getNodeCondition() {
        return firstPresent(attributes, "ranges", "predicate", "filter", "on", "hash_cond");
    }

    @Nullable
    @Override
    public String getNodeDescription() {
        return null;
    }

    @Nullable
    public TcsPlanNode getParent() {
        return parent;
    }

    @NotNull
    public List<TcsPlanNode> getNested() {
        return nested;
    }

    /** Test/helper accessor. */
    @Nullable
    public String getAttribute(@NotNull String key) {
        return attributes.get(key);
    }

    @NotNull
    public Map<String, String> getAttributes() {
        return Collections.unmodifiableMap(attributes);
    }

    @NotNull
    public Map<String, String> getMetrics() {
        return Collections.unmodifiableMap(metrics);
    }

    /** Test/helper accessor: returns a metric value parsed as Long, or null. */
    @Nullable
    public Long getMetric(@NotNull String key) {
        String v = metrics.get(key);
        return v == null ? null : parseLeadingLong(v);
    }

    public int getIndent() {
        return indent;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(nodeType);
        if (entity != null) {
            sb.append(" [").append(entity).append("]");
        }
        String rows = metrics.get("output_rows");
        if (rows != null) {
            sb.append(" (rows=").append(rows);
            String dur = metrics.get("elapsed_compute");
            if (dur != null) {
                sb.append(", dur=").append(dur);
            }
            sb.append(")");
        }
        return sb.toString();
    }

    //////////////////////////////////////////////////////////
    // DBCPlanCostNode

    @Override
    public Number getNodeCost() {
        return null; // DataFusion emits no estimated cost
    }

    @Override
    public Number getNodePercent() {
        return null;
    }

    @Override
    public Number getNodeDuration() {
        String v = metrics.get("elapsed_compute");
        return v == null ? null : parseLeadingDouble(v);
    }

    @Override
    public Number getNodeRowCount() {
        String v = metrics.get("output_rows");
        return v == null ? null : parseLeadingLong(v);
    }

    @Nullable
    private static Long parseLeadingLong(@NotNull String s) {
        Number n = parseLeadingNumber(s);
        return n == null ? null : n.longValue();
    }

    @Nullable
    private static Double parseLeadingDouble(@NotNull String s) {
        Number n = parseLeadingNumber(s);
        return n == null ? null : n.doubleValue();
    }

    /**
     * Extracts the leading numeric portion of a metric value such as
     * {@code "123.456µs"} (-> 123.456) or {@code "1"} (-> 1).
     */
    @Nullable
    private static Number parseLeadingNumber(@NotNull String s) {
        int end = 0;
        boolean seenDot = false;
        while (end < s.length()) {
            char c = s.charAt(end);
            if (c == '.') {
                if (seenDot) {
                    break;
                }
                seenDot = true;
                end++;
            } else if (c >= '0' && c <= '9') {
                end++;
            } else {
                break;
            }
        }
        if (end == 0) {
            return null;
        }
        String num = s.substring(0, end);
        return seenDot ? CommonUtils.toDouble(num) : CommonUtils.toLong(num);
    }

    @Nullable
    DBPDataSource getDataSource() {
        return dataSource;
    }

    //////////////////////////////////////////////////////////
    // DBPPropertySource -- expose all parsed attributes as viewer columns

    @NotNull
    @Override
    public Object getEditableValue() {
        return this;
    }

    @NotNull
    @Override
    public DBPPropertyDescriptor[] getProperties() {
        DBPPropertyDescriptor[] props = new DBPPropertyDescriptor[attributes.size()];
        int index = 0;
        for (Map.Entry<String, String> attr : attributes.entrySet()) {
            props[index++] = new PropertyDescriptor(
                    "Details",
                    attr.getKey(),
                    attr.getKey(),
                    null,
                    String.class,
                    false,
                    null,
                    null,
                    false);
        }
        return props;
    }

    @Nullable
    @Override
    public Object getPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {
        return attributes.get(id);
    }

    @Override
    public boolean isPropertySet(@NotNull String id) {
        return false;
    }

    @Override
    public boolean isPropertyResettable(@NotNull String id) {
        return false;
    }

    @Override
    public void resetPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id) {
    }

    @Override
    public void resetPropertyValueToDefault(@NotNull String id) {
    }

    @Override
    public void setPropertyValue(@Nullable DBRProgressMonitor monitor, @NotNull String id, @Nullable Object value) {
    }
}
