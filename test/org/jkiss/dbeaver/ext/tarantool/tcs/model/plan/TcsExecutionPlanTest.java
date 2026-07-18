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

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link TcsExecutionPlan} plan-row selection and EXPLAIN SQL
 * building. The {@code plan_type} keys used here are the strings TCS actually
 * emits (verified by running EXPLAIN / EXPLAIN ANALYZE / EXPLAIN ANALYZE VERBOSE
 * against TCS); they must stay in sync with
 * {@link TcsExecutionPlan#selectPlanRow}.
 *
 * <p>Same package as {@link TcsExecutionPlan} so the package-private
 * {@code selectPlanRow} is reachable. DBeaver-coupled (run via {@code make test}).</p>
 */
public class TcsExecutionPlanTest {

    // ---- getPlanQueryString ----

    @Test
    public void planQueryStringPlainExplain() {
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", false, false);
        assertEquals("EXPLAIN SELECT 1", plan.getPlanQueryString());
    }

    @Test
    public void planQueryStringAnalyze() {
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", true, false);
        assertEquals("EXPLAIN ANALYZE SELECT 1", plan.getPlanQueryString());
    }

    @Test
    public void planQueryStringAnalyzeVerbose() {
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", true, true);
        assertEquals("EXPLAIN ANALYZE VERBOSE SELECT 1", plan.getPlanQueryString());
    }

    // ---- selectPlanRow: non-analyze ----

    @Test
    public void selectPlanRowNonAnalyzePrefersPhysical() {
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", false, false);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("logical_plan", "LOGICAL");
        plans.put("physical_plan", "PHYSICAL");
        assertEquals("PHYSICAL", plan.selectPlanRow(plans));
    }

    @Test
    public void selectPlanRowNonAnalyzeFallsBackToLogical() {
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", false, false);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("logical_plan", "LOGICAL");
        assertEquals("LOGICAL", plan.selectPlanRow(plans));
    }

    @Test
    public void selectPlanRowNonAnalyzeFallsBackToLastRow() {
        // Neither physical_plan nor logical_plan present -> last row value.
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", false, false);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("parsed", "P");
        plans.put("formatted_plan", "F");
        assertEquals("F", plan.selectPlanRow(plans));
    }

    // ---- selectPlanRow: analyze ----

    @Test
    public void selectPlanRowAnalyzePrefersFullMetrics() {
        // VERBOSE emits both plan rows plus Output Rows / Duration; Full Metrics wins.
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", true, true);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("Plan with Metrics", "METRICS");
        plans.put("Plan with Full Metrics", "FULL");
        plans.put("Output Rows", "1");
        plans.put("Duration", "1µs");
        assertEquals("FULL", plan.selectPlanRow(plans));
    }

    @Test
    public void selectPlanRowAnalyzeWithoutFullMetrics() {
        // Plain ANALYZE emits only "Plan with Metrics".
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", true, false);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("Plan with Metrics", "METRICS");
        assertEquals("METRICS", plan.selectPlanRow(plans));
    }

    @Test
    public void selectPlanRowAnalyzeNoMetricsReturnsNull() {
        // analyze=true but no metrics rows -> null.
        TcsExecutionPlan plan = new TcsExecutionPlan("SELECT 1", true, false);
        Map<String, String> plans = new LinkedHashMap<>();
        plans.put("logical_plan", "L");
        assertNull(plan.selectPlanRow(plans));
    }
}
