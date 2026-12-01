package com.roaderagent.core.model;

import java.util.List;

/**
 * Raised when an archive or index violates the import limits or escapes the import root.
 */
public class ModelImportException extends Exception
{
    private final List<String> diagnostics;

    public ModelImportException(String message, List<String> diagnostics)
    {
        super(message);
        this.diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    /**
     * Returns safe diagnostics that do not contain file contents.
     *
     * @return diagnostics
     */
    public List<String> getDiagnostics()
    {
        return diagnostics;
    }
}
