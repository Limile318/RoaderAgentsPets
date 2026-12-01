package com.roaderagent.core.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Result of scanning a model library. Counts are reported as scanned and loadable so a
 * compatibility claim never hides failures.
 */
public final class ModelImportReport
{
    public final String sourcePath;
    public final int scannedCount;
    public final int loadableCount;
    public final List<ModelEntry> entries;
    public final List<String> failures;
    public final List<String> importDiagnostics;
    public final boolean bundledAssetsIncluded;

    public ModelImportReport(
            String sourcePath,
            int scannedCount,
            int loadableCount,
            List<ModelEntry> entries,
            List<String> failures,
            List<String> importDiagnostics)
    {
        this.sourcePath = sourcePath;
        this.scannedCount = scannedCount;
        this.loadableCount = loadableCount;
        this.entries = new ArrayList<>(entries);
        this.failures = new ArrayList<>(failures);
        this.importDiagnostics = new ArrayList<>(importDiagnostics);
        this.bundledAssetsIncluded = false;
    }

    /**
     * Returns a one-line summary.
     *
     * @return summary text
     */
    public String summary()
    {
        return "扫描 " + scannedCount + " 条，可加载 " + loadableCount + " 条，失败 " + failures.size() + " 条";
    }
}
