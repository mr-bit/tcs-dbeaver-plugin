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

package org.jkiss.dbeaver.ext.tarantool.tcs.ui.config;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.ext.tarantool.tcs.model.plan.TcsQueryPlanner;
import org.jkiss.dbeaver.model.edit.DBECommandContext;
import org.jkiss.dbeaver.model.edit.DBEObjectConfigurator;
import org.jkiss.dbeaver.model.exec.plan.DBCQueryPlannerConfiguration;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.ui.UITask;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.BaseDialog;

import java.util.Map;

/**
 * EXPLAIN options dialog for TCS: ANALYZE and VERBOSE checkboxes. VERBOSE is only
 * meaningful with ANALYZE (it switches ANALYZE to the "Plan with Full Metrics" row).
 *
 * <p>Registered in {@code plugin.xml} via {@code org.jkiss.dbeaver.databaseEditor}
 * for object type {@link TcsQueryPlanner}; resolved by {@code ExplainPlanViewer}
 * through {@code GeneralUtils.adapt(planner, DBEObjectConfigurator.class)}.</p>
 */
public class TcsExplainPlanConfigurator implements DBEObjectConfigurator<DBCQueryPlannerConfiguration> {

    // Persisted between explains, like the PostgreSQL configurator.
    private static boolean analyze;
    private static boolean verbose;

    @Nullable
    @Override
    public DBCQueryPlannerConfiguration configureObject(
            @NotNull DBRProgressMonitor monitor,
            @Nullable DBECommandContext commandContext,
            @Nullable Object container,
            @NotNull DBCQueryPlannerConfiguration configuration,
            @NotNull Map<String, Object> options
    ) {
        return new UITask<DBCQueryPlannerConfiguration>() {
            @Override
            protected DBCQueryPlannerConfiguration runTask() {
                PlanConfigDialog dialog = new PlanConfigDialog();
                if (dialog.open() == IDialogConstants.OK_ID) {
                    Map<String, Object> parameters = configuration.getParameters();
                    parameters.put(TcsQueryPlanner.PARAM_ANALYZE, analyze);
                    parameters.put(TcsQueryPlanner.PARAM_VERBOSE, verbose);
                    return configuration;
                }
                return null;
            }
        }.execute();
    }

    private static class PlanConfigDialog extends BaseDialog {

        private Button verboseCheckbox;

        PlanConfigDialog() {
            super(UIUtils.getActiveWorkbenchShell(), "EXPLAIN options", null);
        }

        @NotNull
        @Override
        protected Composite createDialogArea(@NotNull Composite parent) {
            Composite dialogArea = super.createDialogArea(parent);
            Composite group = UIUtils.createTitledComposite(dialogArea, "EXPLAIN options", 2, GridData.FILL_BOTH);

            Button analyzeCheckbox = UIUtils.createCheckbox(
                    group, "ANALYZE",
                    "Execute the query and collect runtime metrics (output_rows, elapsed_compute).",
                    analyze, 2);
            analyzeCheckbox.addSelectionListener(new SelectionAdapter() {
                @Override
                public void widgetSelected(SelectionEvent e) {
                    analyze = analyzeCheckbox.getSelection();
                    if (verboseCheckbox != null) {
                        verboseCheckbox.setEnabled(analyze);
                        if (!analyze) {
                            verboseCheckbox.setSelection(false);
                            verbose = false;
                        }
                    }
                }
            });

            verboseCheckbox = UIUtils.createCheckbox(
                    group, "VERBOSE",
                    "Show full per-operator metrics (only meaningful with ANALYZE).",
                    verbose, 2);
            verboseCheckbox.setEnabled(analyze);
            verboseCheckbox.addSelectionListener(new SelectionAdapter() {
                @Override
                public void widgetSelected(SelectionEvent e) {
                    verbose = verboseCheckbox.getSelection();
                }
            });

            return dialogArea;
        }
    }
}
