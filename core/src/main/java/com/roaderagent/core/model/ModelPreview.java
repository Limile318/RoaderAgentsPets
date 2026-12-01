package com.roaderagent.core.model;

/**
 * Static preview information. The v1 build does not embed a Spine runtime, so even a fully
 * valid model is reported as static-preview-only rather than as animation-compatible.
 *
 * @param imagePath first atlas page image
 * @param pageCount number of atlas pages
 * @param animationAvailable false in v1
 * @param note compatibility limitation
 */
public record ModelPreview(String imagePath, int pageCount, boolean animationAvailable, String note)
{
}
