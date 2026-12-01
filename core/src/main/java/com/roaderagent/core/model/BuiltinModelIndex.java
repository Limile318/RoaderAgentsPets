package com.roaderagent.core.model;

import java.util.List;

/**
 * Stable identifiers for the four bundled dynamic avatars. The order is fixed and is also the
 * priority order when two bundled entries normalize to the same played frames.
 */
public final class BuiltinModelIndex
{
    /**
     * One bundled model descriptor.
     *
     * @param id stable model id
     * @param displayName product display name
     * @param animationId manifest animation id
     * @param licenseNote distribution note
     */
    public record Builtin(String id, String displayName, String animationId, String licenseNote)
    {
    }

    public static final String RESOURCE_ROOT = "builtin-models";
    public static final String MANIFEST_RESOURCE = "animations/idle-floating-blink.json";
    public static final String ATLAS_RESOURCE = "animations/idle-floating-blink.png";

    private static final List<Builtin> ENTRIES = List.of(
            new Builtin("birthday-amiya", "阿米娅（生日）", "idle-floating-blink",
                    "development-test：公开分发前须核实再分发授权"),
            new Builtin("doctor-amiya", "阿米娅（医生）", "idle-floating-blink",
                    "development-test：公开分发前须核实再分发授权"),
            new Builtin("kaltsit", "凯尔希", "idle-floating-blink",
                    "development-test：公开分发前须核实再分发授权"),
            new Builtin("origin-amiya", "阿米娅（近卫）", "idle-floating-blink",
                    "development-test：公开分发前须核实再分发授权"));

    private BuiltinModelIndex()
    {
    }

    /**
     * Returns the fixed bundled model list.
     *
     * @return immutable list
     */
    public static List<Builtin> entries()
    {
        return ENTRIES;
    }

    /**
     * Returns the stable key for one bundled model.
     *
     * @param builtin bundled model
     * @return stable key
     */
    public static String keyOf(Builtin builtin)
    {
        return "builtin/" + builtin.id() + "#" + builtin.animationId();
    }
}
