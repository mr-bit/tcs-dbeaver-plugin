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

package org.jkiss.dbeaver.ext.tarantool.tcs.test;

import org.jkiss.dbeaver.ext.tarantool.tcs.model.plan.TcsPlanNode;
import org.jkiss.dbeaver.ext.tarantool.tcs.model.plan.TcsPlanParser;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanNodeKind;
import org.jkiss.dbeaver.model.preferences.DBPPropertyDescriptor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class TcsPlanParserTest {

    private static final String PLAIN_PLAN = String.join("\n",
            "UnionExec",
            "  DeltaBufferFilterExec",
            "    IndexScanExec: table=tcs.public.t, index=tcs.public.t.idx, ranges=[foo >= 14], direct_projection=[foo, id], indirect_projection=[bar]",
            "  FilterExec: foo@2 >= 14, projection=[foo@2, bar@3]",
            "    DeltaBufferExec: table=tcs.public.t"
    );

    @Test
    public void parsesTreeStructureFromIndent() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(PLAIN_PLAN, false);
        assertEquals(1, roots.size(), "single root");

        TcsPlanNode union = roots.get(0);
        assertEquals("UnionExec", union.getNodeType());
        assertEquals(2, union.getNested().size(), "union has two children");

        TcsPlanNode deltaFilter = union.getNested().get(0);
        assertEquals("DeltaBufferFilterExec", deltaFilter.getNodeType());
        assertSame(union, deltaFilter.getParent());

        assertEquals(1, deltaFilter.getNested().size(), "deltaFilter has one child");
        TcsPlanNode indexScan = deltaFilter.getNested().get(0);
        assertEquals("IndexScanExec", indexScan.getNodeType());
        assertSame(deltaFilter, indexScan.getParent());

        TcsPlanNode filter = union.getNested().get(1);
        assertEquals("FilterExec", filter.getNodeType());
        assertEquals(1, filter.getNested().size());
        assertEquals("DeltaBufferExec", filter.getNested().get(0).getNodeType());
    }

    @Test
    public void parsesAttributesByKeyValue() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(PLAIN_PLAN, false);
        TcsPlanNode indexScan = roots.get(0).getNested().get(0).getNested().get(0);
        assertEquals("tcs.public.t", indexScan.getAttribute("table"));
        assertEquals("[foo >= 14]", indexScan.getAttribute("ranges"));
        assertEquals("[foo, id]", indexScan.getAttribute("direct_projection"));
    }

    @Test
    public void emptyPlanReturnsEmptyList() {
        assertTrue(TcsPlanParser.parse("", false).isEmpty());
        assertTrue(TcsPlanParser.parse(null, false).isEmpty());
    }

    @Test
    public void mapsOperatorNamesToPlanNodeKind() {
        assertEquals(DBCPlanNodeKind.UNION, parseSingle("UnionExec").getNodeKind());
        assertEquals(DBCPlanNodeKind.INDEX_SCAN, parseSingle("IndexScanExec: table=t").getNodeKind());
        assertEquals(DBCPlanNodeKind.FILTER, parseSingle("FilterExec: predicate=a=1").getNodeKind());
        assertEquals(DBCPlanNodeKind.SORT, parseSingle("SortExec: expr=[a@0 ASC]").getNodeKind());
        assertEquals(DBCPlanNodeKind.AGGREGATE, parseSingle("AggregateExec: mode=Single, aggr=[count(1)]").getNodeKind());
        assertEquals(DBCPlanNodeKind.JOIN, parseSingle("HashJoinExec: on=[a@0=b@0]").getNodeKind());
        assertEquals(DBCPlanNodeKind.TABLE_SCAN, parseSingle("DataSourceExec: partitions=1").getNodeKind());
        assertEquals(DBCPlanNodeKind.MODIFY, parseSingle("DmlExec: op=delete, table=t").getNodeKind());
        assertEquals(DBCPlanNodeKind.DEFAULT, parseSingle("CoalescePartitionsExec").getNodeKind());
    }

    private static final String ANALYZE_PLAN = String.join("\n",
            "ProjectionExec: expr=[column1@0 as x], metrics=[output_rows=1, elapsed_compute=123.456µs]",
            "  DataSourceExec: partitions=1, partition_sizes=[1], metrics=[output_rows=1, elapsed_compute=456µs]"
    );

    @Test
    public void parsesAnalyzeMetricsWhenAnalyzeTrue() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(ANALYZE_PLAN, true);
        TcsPlanNode projection = roots.get(0);
        assertEquals(1L, projection.getMetric("output_rows"));
        // metrics are NOT stored in attributes
        assertNull(projection.getAttribute("metrics"));

        TcsPlanNode scan = projection.getNested().get(0);
        assertEquals(1L, scan.getMetric("output_rows"));
    }

    @Test
    public void analyzeMetricsNotExtractedWhenAnalyzeFalse() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(ANALYZE_PLAN, false);
        TcsPlanNode projection = roots.get(0);
        // plain EXPLAIN: metrics stays as a regular attribute
        assertEquals("[output_rows=1, elapsed_compute=123.456µs]", projection.getAttribute("metrics"));
        assertNull(projection.getMetric("output_rows"));
    }

    @Test
    public void costNodeAccessorsReadMetrics() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(ANALYZE_PLAN, true);
        TcsPlanNode projection = roots.get(0);
        assertEquals(1L, projection.getNodeRowCount());
        assertEquals(123.456, projection.getNodeDuration().doubleValue(), 1e-9);
        assertNull(projection.getNodeCost());
    }

    @Test
    public void analyzeMetricsOnNoColonNode() {
        // EXPLAIN ANALYZE appends ", metrics=[...]" even to operators with no other
        // attributes (no ':'). The metrics must be parsed out, not left in nodeType.
        String plan = "DataSourceExec\n  PlaceholderRowExec, metrics=[output_rows=0]";
        List<TcsPlanNode> roots = TcsPlanParser.parse(plan, true);
        TcsPlanNode ph = roots.get(0).getNested().get(0);
        assertEquals("PlaceholderRowExec", ph.getNodeType());
        assertEquals(0L, ph.getMetric("output_rows"));
        assertTrue(ph.getAttributes().isEmpty());
    }

    @Test
    public void nodeToStringAndPropertySourceAreReadable() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(ANALYZE_PLAN, true);
        TcsPlanNode projection = roots.get(0);
        String s = projection.toString();
        assertTrue(s.startsWith("ProjectionExec"), "toString: " + s);
        assertTrue(s.contains("rows=1"), "toString should include metrics: " + s);

        DBPPropertyDescriptor[] props = projection.getProperties();
        boolean hasExpr = false;
        for (DBPPropertyDescriptor p : props) {
            if ("expr".equals(p.getId())) {
                hasExpr = true;
                break;
            }
        }
        assertTrue(hasExpr, "DBPPropertySource should expose the 'expr' attribute");
        assertEquals("[column1@0 as x]", projection.getPropertyValue(null, "expr"));
    }

    // VERBOSE ("Plan with Full Metrics") uses {partition=0,...} suffixes on
    // metric keys and commas inside {...}. Verifies the parser strips the
    // suffix and doesn't split on commas inside {}.
    private static final String VERBOSE_PLAN = String.join("\n",
            "ProjectionExec: expr=[1 as Int64(1)], metrics=[expr_0_eval_time{partition=0, expr=1 AS Int64(1)}=1.28µs, start_timestamp{partition=0}=2026-07-22 UTC, elapsed_compute{partition=0}=2.45µs, output_rows{partition=0}=1, output_bytes{partition=0}=8.0 B]",
            "  PlaceholderRowExec, metrics=[]"
    );

    @Test
    public void parsesVerboseMetricsWithPartitionSuffix() {
        List<TcsPlanNode> roots = TcsPlanParser.parse(VERBOSE_PLAN, true);
        TcsPlanNode projection = roots.get(0);

        // output_rows{partition=0}=1 → key "output_rows", value 1 (not "0}=1").
        assertEquals(1L, projection.getMetric("output_rows"));
        assertEquals(1L, projection.getNodeRowCount());

        // elapsed_compute{partition=0}=2.45µs → key "elapsed_compute", value 2.45µs.
        assertEquals(2.45, projection.getNodeDuration().doubleValue(), 1e-9);

        // The comma inside {partition=0, expr=1 AS Int64(1)} must NOT split the
        // token — expr_0_eval_time should be a single metric key.
        assertNotNull(projection.getMetrics().get("expr_0_eval_time"),
                "expr_0_eval_time should be a single key (comma inside {} must not split)");
        // Value should be "1.28µs", not a fragment from a split.
        assertEquals("1.28µs", projection.getMetrics().get("expr_0_eval_time"));

        // start_timestamp{partition=0}=2026-07-22 UTC → key "start_timestamp".
        assertNotNull(projection.getMetrics().get("start_timestamp"),
                "start_timestamp key should be stripped of {partition=0}");

        // PlaceholderRowExec has empty metrics=[].
        TcsPlanNode placeholder = projection.getNested().get(0);
        assertNull(placeholder.getMetric("output_rows"));
    }

    private TcsPlanNode parseSingle(String plan) {
        List<TcsPlanNode> roots = TcsPlanParser.parse(plan, false);
        assertEquals(1, roots.size());
        return roots.get(0);
    }
}
