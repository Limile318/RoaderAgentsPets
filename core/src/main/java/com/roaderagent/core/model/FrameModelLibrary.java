package com.roaderagent.core.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.util.Json;
import com.roaderagent.core.util.TextSanitizer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Imports the v2.0 frame-based model package: a UTF-8 {@code roader-model.json} at the root of a
 * directory (or of an already extracted ZIP) plus transparent PNG frames or sprite-atlas regions.
 *
 * <p>Validation is per skin and per action. A rejected action is reported with its skin and
 * reason but does not hide the other actions; a skin without a usable {@code idle} action is
 * never offered as an animation skin. The importer only accepts relative paths inside the
 * package, rejects links/reparse points, and applies the same file-count and size limits as the
 * legacy ArkPets importer.</p>
 */
public final class FrameModelLibrary
{
    public static final String MANIFEST_NAME = "roader-model.json";
    public static final String ATLAS_MANIFEST_NAME = "animation.json";
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_FPS = 30;
    public static final int MAX_FRAMES_PER_ACTION = 300;
    public static final int MAX_PNG_EDGE = 4096;
    public static final int MAX_FILES = 20000;
    public static final long MAX_TOTAL_BYTES = 512L * 1024L * 1024L;
    public static final long MAX_FILE_BYTES = 64L * 1024L * 1024L;
    public static final long MAX_DURATION_MS = 24L * 60L * 60L * 1000L;
    private static final long MAX_MANIFEST_BYTES = 2L * 1024L * 1024L;
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:.*");

    /**
     * Indicates whether a directory contains the frame package manifest at its root.
     *
     * @param root candidate directory
     * @return true when {@code roader-model.json} is a regular file
     */
    public boolean hasManifest(Path root)
    {
        return root != null && Files.isRegularFile(root.resolve(MANIFEST_NAME), LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * Finds v2.8 atlas manifests directly inside a directory. A manifest is recognized by its
     * declared ids and atlas field, never by file name, so a user can keep the original
     * {@code idle-floating-blink.json} next to its PNG.
     *
     * @param root candidate directory
     * @return manifests in stable file-name order
     * @throws IOException when the directory cannot be listed
     */
    public List<Path> findAtlasManifests(Path root) throws IOException
    {
        if (root == null || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
        {
            return List.of();
        }
        List<Path> found = new ArrayList<>();
        try (var stream = Files.list(root))
        {
            List<Path> files = stream
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)
                            .endsWith(".json"))
                    .sorted()
                    .toList();
            for (Path file : files)
            {
                if (looksLikeAtlasManifest(file))
                {
                    found.add(file);
                }
            }
        }
        return found;
    }

    /**
     * Indicates whether a directory contains at least one recognizable atlas manifest.
     *
     * @param root candidate directory
     * @return true when an atlas manifest exists
     */
    public boolean hasAtlasManifest(Path root)
    {
        try
        {
            return !findAtlasManifests(root).isEmpty();
        }
        catch (IOException exception)
        {
            return false;
        }
    }

    private boolean looksLikeAtlasManifest(Path file)
    {
        try
        {
            if (Files.size(file) > MAX_MANIFEST_BYTES)
            {
                return false;
            }
            JsonNode node = Json.mapper().readTree(Files.readString(file, StandardCharsets.UTF_8));
            return node != null && node.isObject()
                    && node.path("schemaVersion").asInt(-1) == SCHEMA_VERSION
                    && !node.path("characterId").asText("").isBlank()
                    && !node.path("animationId").asText("").isBlank()
                    && !node.path("atlas").asText("").isBlank();
        }
        catch (Exception exception)
        {
            return false;
        }
    }

    /**
     * Imports every atlas manifest in a user-selected directory into the managed model root.
     *
     * @param root selected directory
     * @param managedRoot current user managed model directory
     * @param sourceLabel human-readable source label
     * @return report with one entry per manifest
     */
    public ModelImportReport importAtlasDirectory(Path root, Path managedRoot, String sourceLabel)
    {
        Path source = root.toAbsolutePath().normalize();
        List<ModelEntry> entries = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        try
        {
            List<Path> manifests = findAtlasManifests(source);
            if (manifests.isEmpty())
            {
                failures.add("目录中没有可识别的 v2.8 图集清单（schemaVersion/characterId/"
                        + "animationId/atlas）");
            }
            for (Path manifest : manifests)
            {
                AtlasResult result = importAtlasManifest(manifest, managedRoot, source);
                entries.add(result.entry);
                failures.addAll(result.failures);
                diagnostics.addAll(result.diagnostics);
            }
        }
        catch (Exception exception)
        {
            failures.add("图集导入失败：" + exception.getClass().getSimpleName());
        }
        int loadable = (int) entries.stream().filter(entry -> entry.loadable).count();
        diagnostics.add(0, "来源：" + sourceLabel + "；格式：v2.8 透明 PNG 图集 + 毫秒时序");
        return new ModelImportReport(source.toString(), entries.size(), loadable, entries, failures,
                diagnostics);
    }

    /**
     * Imports one v2.8 atlas manifest and its PNG into the managed model root.
     *
     * @param manifestFile manifest selected by the user
     * @param managedRoot current user managed model directory
     * @param sourceRoot original source root used for the stable key
     * @return one entry and its non-fatal notes
     */
    public AtlasResult importAtlasManifest(Path manifestFile, Path managedRoot, Path sourceRoot)
    {
        List<String> failures = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        ModelEntry entry = new ModelEntry();
        Path source = manifestFile.toAbsolutePath().normalize();
        Path sourceRootPath = (sourceRoot == null ? source.getParent() : sourceRoot)
                .toAbsolutePath().normalize();
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
        {
            failures.add("清单不存在：" + source.getFileName());
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "清单不存在";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (Files.isSymbolicLink(source) || isReparsePoint(source))
        {
            failures.add("清单是符号链接或重解析点，已拒绝");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "清单是符号链接或重解析点";
            return new AtlasResult(entry, failures, diagnostics);
        }
        long manifestSize;
        try
        {
            manifestSize = Files.size(source);
        }
        catch (IOException exception)
        {
            manifestSize = Long.MAX_VALUE;
        }
        if (manifestSize > MAX_MANIFEST_BYTES)
        {
            failures.add("清单超过 2 MiB");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "清单超过 2 MiB";
            return new AtlasResult(entry, failures, diagnostics);
        }
        JsonNode root;
        try
        {
            String text = Files.readString(source, StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF')
            {
                text = text.substring(1);
            }
            root = Json.mapper().readTree(text);
        }
        catch (Exception exception)
        {
            failures.add("清单解析失败：" + exception.getClass().getSimpleName());
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "清单解析失败";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (root == null || !root.isObject())
        {
            failures.add("清单根节点必须是对象");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "清单根节点必须是对象";
            return new AtlasResult(entry, failures, diagnostics);
        }
        String characterId = text(root, "characterId", "").trim();
        String animationId = text(root, "animationId", "").trim();
        String atlasName = text(root, "atlas", "").trim();
        entry.key = normalizeKey(sourceRootPath.toString()) + "#"
                + normalizeKey(characterId) + "#" + normalizeKey(animationId);
        entry.displayName = TextSanitizer.singleLine(characterId.isBlank() ? "导入头像" : characterId,
                120);
        entry.group = "v2.8 图集";
        entry.skin = TextSanitizer.singleLine(animationId.isBlank() ? "default" : animationId, 80);
        entry.directory = sourceRootPath.toString();
        entry.format = ModelEntry.FORMAT_ATLAS_PNG;
        entry.source = "用户导入：" + sourceRootPath;
        entry.licenseNote = "用户自备图集；未随 RoaderAgent 分发，请自行确认素材授权";
        entry.importedAt = Instant.now();
        entry.implicit = false;

        if (root.path("schemaVersion").asInt(-1) != SCHEMA_VERSION)
        {
            failures.add("schemaVersion 必须是整数 1");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "schemaVersion 必须是整数 1";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (characterId.isBlank() || animationId.isBlank())
        {
            failures.add("characterId 和 animationId 必须是非空字符串");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "characterId 或 animationId 为空";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (atlasName.isBlank())
        {
            failures.add("atlas 不能为空");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas 为空";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (!"row-major".equals(text(root, "frameOrder", "")))
        {
            failures.add("frameOrder 必须是 row-major");
        }
        if (!root.path("loop").asBoolean(false))
        {
            failures.add("loop 必须是 true");
        }
        Integer frameWidth = positiveInt(root, "frameWidth");
        Integer frameHeight = positiveInt(root, "frameHeight");
        Integer columns = positiveInt(root, "columns");
        Integer rows = positiveInt(root, "rows");
        Integer frameCount = positiveInt(root, "frameCount");
        if (frameWidth == null || frameHeight == null || columns == null || rows == null
                || frameCount == null)
        {
            failures.add("frameWidth/frameHeight/columns/rows/frameCount 必须是正整数");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "帧尺寸或网格字段无效";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (frameCount > MAX_FRAMES_PER_ACTION)
        {
            failures.add("frameCount 超过 " + MAX_FRAMES_PER_ACTION);
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "frameCount 超过上限";
            return new AtlasResult(entry, failures, diagnostics);
        }
        Path sourceAtlas;
        try
        {
            sourceAtlas = resolveInside(source.getParent(), atlasName);
        }
        catch (ModelImportException exception)
        {
            failures.add("atlas 路径被拒绝：" + atlasName);
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas 路径被拒绝";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (Files.isSymbolicLink(sourceAtlas) || isReparsePoint(sourceAtlas)
                || !Files.isRegularFile(sourceAtlas, LinkOption.NOFOLLOW_LINKS))
        {
            failures.add("atlas 不是受管目录内的普通 PNG：" + atlasName);
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas 文件不可读";
            return new AtlasResult(entry, failures, diagnostics);
        }
        long atlasSize;
        try
        {
            atlasSize = Files.size(sourceAtlas);
        }
        catch (IOException exception)
        {
            atlasSize = Long.MAX_VALUE;
        }
        if (atlasSize > MAX_FILE_BYTES)
        {
            failures.add("atlas 超过 64 MiB");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas 超过 64 MiB";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if ((long) frameWidth > MAX_PNG_EDGE || (long) frameHeight > MAX_PNG_EDGE)
        {
            failures.add("单帧尺寸超过 " + MAX_PNG_EDGE + " px");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "单帧尺寸超过上限";
            return new AtlasResult(entry, failures, diagnostics);
        }
        ImageInfo atlasInfo;
        try
        {
            atlasInfo = decode(sourceAtlas);
        }
        catch (Exception exception)
        {
            failures.add("atlas PNG 读取失败：" + atlasName);
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas PNG 读取失败";
            return new AtlasResult(entry, failures, diagnostics);
        }
        if (atlasInfo.width > MAX_PNG_EDGE || atlasInfo.height > MAX_PNG_EDGE)
        {
            failures.add("atlas 边长超过 " + MAX_PNG_EDGE + " px");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "atlas 边长超过上限";
            return new AtlasResult(entry, failures, diagnostics);
        }
        try
        {
            long expectedWidth = Math.multiplyExact((long) frameWidth, (long) columns);
            long expectedHeight = Math.multiplyExact((long) frameHeight, (long) rows);
            if (expectedWidth != atlasInfo.width || expectedHeight != atlasInfo.height)
            {
                failures.add("图集实际尺寸 " + atlasInfo.width + "x" + atlasInfo.height
                        + " 与 frameWidth×columns / frameHeight×rows 不一致");
                entry.loadable = false;
                entry.capability = ModelEntry.CAPABILITY_NONE;
                entry.validationNote = "图集尺寸与网格声明不一致";
                return new AtlasResult(entry, failures, diagnostics);
            }
        }
        catch (ArithmeticException exception)
        {
            failures.add("网格尺寸乘法溢出");
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "网格尺寸乘法溢出";
            return new AtlasResult(entry, failures, diagnostics);
        }
        long gridCells = (long) columns * rows;
        if (frameCount > gridCells)
        {
            failures.add("frameCount " + frameCount + " 超过网格格数 " + gridCells);
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "frameCount 超过网格格数";
            return new AtlasResult(entry, failures, diagnostics);
        }

        List<Integer> durations = new ArrayList<>();
        String timingNote = null;
        JsonNode durationNode = root.get("frameDurationsMs");
        long declaredDuration = root.path("durationMs").asLong(-1);
        long total = 0;
        boolean timingValid = durationNode != null && durationNode.isArray()
                && durationNode.size() == frameCount;
        if (timingValid)
        {
            for (JsonNode value : durationNode)
            {
                if (!value.isInt() || value.asInt() <= 0)
                {
                    timingValid = false;
                    break;
                }
                durations.add(value.asInt());
                total += value.asInt();
                if (total > MAX_DURATION_MS)
                {
                    timingValid = false;
                    break;
                }
            }
        }
        if (!timingValid)
        {
            timingNote = "逐帧时长无效或与帧数不一致；仅显示首帧";
            durations.clear();
            total = 0;
        }
        else if (declaredDuration != total)
        {
            timingNote = "durationMs 与逐帧时长之和 " + total + " 不一致；仅显示首帧";
            timingValid = false;
            durations.clear();
            total = 0;
        }

        // Every declared frame must contain at least one visible pixel. A transparent last or
        // middle frame is a broken tail, so the safe degradation is the visible first frame.
        boolean framesVisible = true;
        try
        {
            BufferedImage atlas = ImageIO.read(sourceAtlas.toFile());
            for (int index = 0; index < frameCount; index++)
            {
                int column = index % columns;
                int row = index / columns;
                if (!hasVisiblePixel(atlas, column * frameWidth, row * frameHeight,
                        frameWidth, frameHeight))
                {
                    framesVisible = false;
                    timingNote = "第 " + index + " 帧没有可见像素；仅显示首帧";
                    break;
                }
            }
        }
        catch (Exception exception)
        {
            framesVisible = false;
            timingNote = "图集像素读取失败；使用默认头像";
        }

        Path targetDirectory = managedRoot.toAbsolutePath().normalize()
                .resolve("imports")
                .resolve("atlas-" + shortHash(entry.key))
                .normalize();
        Path targetManifest = targetDirectory.resolve(ATLAS_MANIFEST_NAME);
        Path targetAtlas = targetDirectory.resolve(sanitizeFileName(sourceAtlas.getFileName().toString()));
        try
        {
            deleteRecursively(targetDirectory);
            Files.createDirectories(targetDirectory);
            Files.copy(source, targetManifest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(sourceAtlas, targetAtlas, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        catch (Exception exception)
        {
            failures.add("复制图集到受管目录失败：" + exception.getClass().getSimpleName());
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "复制到受管目录失败";
            return new AtlasResult(entry, failures, diagnostics);
        }
        entry.directory = targetDirectory.toString();
        entry.previewImage = targetAtlas.toString();
        entry.frameFiles = List.of(targetAtlas.toString());

        int usableFrames = framesVisible ? frameCount : 1;
        List<FrameRef> frames = new ArrayList<>();
        for (int index = 0; index < usableFrames; index++)
        {
            int column = index % columns;
            int row = index / columns;
            frames.add(new FrameRef(targetAtlas.toString(), column * frameWidth,
                    row * frameHeight, frameWidth, frameHeight));
        }
        List<Integer> usableDurations;
        if (framesVisible && timingValid)
        {
            usableDurations = new ArrayList<>(durations);
        }
        else
        {
            usableDurations = new ArrayList<>(List.of(Math.max(1, (int) Math.min(1000L,
                    total == 0 ? 1000L : total))));
        }
        int fps = Math.max(1, Math.min(MAX_FPS, Math.round(1000f * usableFrames
                / Math.max(1f, (float) usableDurations.stream().mapToInt(Integer::intValue).sum()))));
        FrameAction idle = new FrameAction("idle", fps, true, frameWidth / 2, frameHeight / 2,
                frames, usableDurations, null);
        List<String> manifestDiagnostics = timingNote == null
                ? List.of() : List.of(timingNote);
        FrameModelManifest manifest = new FrameModelManifest(SCHEMA_VERSION, entry.displayName,
                entry.group, animationId, animationId, targetManifest.toString(), List.of(idle),
                manifestDiagnostics);
        if (framesVisible)
        {
            entry.animation = manifest;
            entry.previewFrame = frames.get(0);
            entry.loadable = true;
        }
        else
        {
            entry.animation = null;
            entry.previewFrame = null;
            entry.loadable = false;
        }
        if (timingValid && framesVisible)
        {
            entry.capability = ModelEntry.CAPABILITY_ANIMATION;
            entry.validationNote = "动画可播放：" + frameCount + " 帧 / " + total + " ms";
            entry.animationNote = "图集 " + atlasInfo.width + "x" + atlasInfo.height
                    + "，" + columns + "×" + rows + " 格，每帧 " + frameWidth + "x" + frameHeight;
            diagnostics.add("图集：" + characterId + "/" + animationId + "，"
                    + frameCount + " 帧，" + total + " ms");
        }
        else if (framesVisible)
        {
            entry.capability = ModelEntry.CAPABILITY_STATIC_PREVIEW;
            entry.validationNote = timingNote;
            entry.animationNote = "仅首帧；" + timingNote;
            failures.add(entry.displayLabel() + "：" + timingNote);
        }
        else
        {
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = timingNote;
            entry.animationNote = timingNote;
            failures.add(entry.displayLabel() + "：" + timingNote);
        }
        return new AtlasResult(entry, failures, diagnostics);
    }

    private boolean hasVisiblePixel(BufferedImage image, int x, int y, int width, int height)
    {
        if (image == null || x < 0 || y < 0 || x + width > image.getWidth()
                || y + height > image.getHeight())
        {
            return false;
        }
        for (int row = y; row < y + height; row++)
        {
            for (int column = x; column < x + width; column++)
            {
                if (((image.getRGB(column, row) >>> 24) & 0xFF) > 0)
                {
                    return true;
                }
            }
        }
        return false;
    }

    private Integer positiveInt(JsonNode node, String field)
    {
        JsonNode value = node.get(field);
        return value != null && value.isInt() && value.asInt() > 0 ? value.asInt() : null;
    }

    private String sanitizeFileName(String name)
    {
        String sanitized = name.replaceAll("[^A-Za-z0-9._-]", "_");
        return sanitized.isBlank() ? "atlas.png" : sanitized;
    }

    private String shortHash(String value)
    {
        try
        {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int index = 0; index < 8; index++)
            {
                builder.append(String.format(Locale.ROOT, "%02x", digest[index]));
            }
            return builder.toString();
        }
        catch (Exception exception)
        {
            return Integer.toHexString(value.hashCode());
        }
    }

    private void deleteRecursively(Path directory) throws IOException
    {
        if (directory == null || !Files.exists(directory, LinkOption.NOFOLLOW_LINKS))
        {
            return;
        }
        try (var stream = Files.walk(directory))
        {
            List<Path> paths = stream.sorted(java.util.Comparator.reverseOrder()).toList();
            for (Path path : paths)
            {
                Files.deleteIfExists(path);
            }
        }
    }

    /**
     * Result of importing one atlas manifest.
     *
     * @param entry imported entry, never null
     * @param failures fatal or degraded reasons
     * @param diagnostics non-fatal notes
     */
    public record AtlasResult(ModelEntry entry, List<String> failures,
            List<String> diagnostics)
    {
        public AtlasResult
        {
            failures = failures == null ? List.of() : List.copyOf(failures);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }
    }

    /**
     * Scans a directory that contains {@code roader-model.json}.
     *
     * @param root package root
     * @param sourceLabel human-readable source description
     * @param sourceKey normalized source path used to build stable model keys
     * @return import report
     * @throws IOException when the manifest cannot be read
     */
    public ModelImportReport scan(Path root, String sourceLabel, String sourceKey) throws IOException
    {
        Path packageRoot = root.toAbsolutePath().normalize();
        List<ModelEntry> entries = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        Path manifestFile = packageRoot.resolve(MANIFEST_NAME);
        if (!Files.isRegularFile(manifestFile, LinkOption.NOFOLLOW_LINKS))
        {
            failures.add("缺少根级 " + MANIFEST_NAME);
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        if (Files.isSymbolicLink(manifestFile))
        {
            failures.add("清单是符号链接，已拒绝");
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        long manifestSize = Files.size(manifestFile);
        if (manifestSize > MAX_MANIFEST_BYTES)
        {
            failures.add("清单超过大小限制：" + manifestSize + " 字节");
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        JsonNode rootNode;
        try
        {
            String manifestText = Files.readString(manifestFile, StandardCharsets.UTF_8);
            if (!manifestText.isEmpty() && manifestText.charAt(0) == '\uFEFF')
            {
                manifestText = manifestText.substring(1);
            }
            rootNode = Json.mapper().readTree(manifestText);
        }
        catch (Exception exception)
        {
            failures.add("清单解析失败：" + exception.getClass().getSimpleName());
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        if (rootNode == null || !rootNode.isObject())
        {
            failures.add("清单根节点必须是对象");
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        JsonNode schema = rootNode.get("schemaVersion");
        if (schema == null || !schema.isInt() || schema.asInt() != SCHEMA_VERSION)
        {
            failures.add("schemaVersion 必须是整数 " + SCHEMA_VERSION);
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        String packageName = text(rootNode, "name", null);
        if (packageName == null || packageName.isBlank())
        {
            failures.add("缺少非空 name");
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }
        String group = text(rootNode, "group", "未分组");
        String author = text(rootNode, "author", null);
        String license = text(rootNode, "license", null);
        String declaredSource = text(rootNode, "source", null);
        String packageAnnotation = author == null ? "" : "作者 " + author;
        if (license != null)
        {
            packageAnnotation += (packageAnnotation.isBlank() ? "" : "；") + "许可 " + license;
        }
        JsonNode skins = rootNode.get("skins");
        if (skins == null || !skins.isArray() || skins.isEmpty())
        {
            failures.add("skins 必须是非空数组");
            return new ModelImportReport(sourceKey, 0, 0, entries, failures, diagnostics);
        }

        String normalizedSource = normalizeKey(sourceKey == null ? packageRoot.toString() : sourceKey);
        Set<String> usedSkinIds = new HashSet<>();
        Set<Path> countedFiles = new HashSet<>();
        long[] totals = new long[]{1, manifestSize};
        int scanned = 0;
        for (JsonNode skinNode : skins)
        {
            scanned++;
            String skinId = text(skinNode, "id", null);
            if (skinId == null || skinId.isBlank())
            {
                failures.add(packageName + "：皮肤缺少非空 id，已跳过");
                continue;
            }
            if (!usedSkinIds.add(skinId))
            {
                failures.add(packageName + "：" + skinId + "：皮肤 id 重复，已跳过");
                continue;
            }
            String skinName = text(skinNode, "name", skinId);
            ModelEntry entry = buildSkin(packageRoot, packageName, group, skinId, skinName,
                    normalizedSource, packageAnnotation, license, declaredSource, skinNode,
                    failures, diagnostics, countedFiles, totals);
            entries.add(entry);
        }
        int loadable = (int) entries.stream().filter(entry -> entry.loadable).count();
        if (totals[0] > MAX_FILES)
        {
            failures.add("引用文件数超过限制：" + totals[0]);
        }
        if (totals[1] > MAX_TOTAL_BYTES)
        {
            failures.add("引用资源总量超过限制：" + totals[1] + " 字节");
        }
        diagnostics.add(0, "来源：" + sourceLabel + "；格式：JavaFX 逐帧 PNG（" + MANIFEST_NAME + "）");
        if (license == null)
        {
            diagnostics.add("包未声明再分发许可；请自行确认素材授权范围");
        }
        return new ModelImportReport(sourceKey, scanned, loadable, entries, failures, diagnostics);
    }

    private ModelEntry buildSkin(
            Path root,
            String packageName,
            String group,
            String skinId,
            String skinName,
            String sourceKey,
            String packageAnnotation,
            String license,
            String declaredSource,
            JsonNode skinNode,
            List<String> failures,
            List<String> diagnostics,
            Set<Path> countedFiles,
            long[] totals)
    {
        ModelEntry entry = new ModelEntry();
        entry.key = sourceKey + "#" + skinId;
        entry.displayName = TextSanitizer.singleLine(packageName, 120);
        entry.group = TextSanitizer.singleLine(group, 80);
        entry.skin = TextSanitizer.singleLine(skinName, 80);
        entry.directory = root.toString();
        entry.format = ModelEntry.FORMAT_FRAME_PNG;
        entry.source = declaredSource == null || declaredSource.isBlank()
                ? (packageAnnotation.isBlank() ? "用户导入" : packageAnnotation)
                : declaredSource;
        entry.licenseNote = license == null || license.isBlank()
                ? "用户自备模型；未随 RoaderAgent 分发，请自行确认素材授权"
                : "来源声明：" + license;
        entry.importedAt = Instant.now();
        entry.implicit = false;

        JsonNode actionsNode = skinNode.get("actions");
        if (actionsNode == null || !actionsNode.isObject() || actionsNode.isEmpty())
        {
            entry.loadable = false;
            entry.capability = ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "皮肤缺少非空 actions";
            entry.animationNote = "不可播放：缺少动作清单";
            failures.add(entry.displayLabel() + "：" + entry.validationNote);
            return entry;
        }

        List<FrameAction> actions = new ArrayList<>();
        List<String> actionErrors = new ArrayList<>();
        Map<Path, ImageInfo> imageCache = new LinkedHashMap<>();
        long skinImageBytes = 0;
        Iterator<Map.Entry<String, JsonNode>> iterator = actionsNode.fields();
        while (iterator.hasNext())
        {
            Map.Entry<String, JsonNode> actionEntry = iterator.next();
            String actionName = actionEntry.getKey();
            FrameAction action = readAction(root, actionName, actionEntry.getValue(), imageCache,
                    countedFiles, totals, failures, diagnostics);
            actions.add(action);
            if (!action.isAvailable())
            {
                actionErrors.add(actionName + "：" + action.error());
            }
        }
        for (Map.Entry<Path, ImageInfo> image : imageCache.entrySet())
        {
            skinImageBytes += (long) image.getValue().width * image.getValue().height * 4L;
        }
        boolean budgetExceeded = skinImageBytes > FrameModelManifest.MAX_SKIN_IMAGE_BYTES;
        if (budgetExceeded)
        {
            failures.add(entry.displayLabel() + "：皮肤解码缓存估算 " + skinImageBytes
                    + " 字节，超过 64 MiB 预算");
        }

        Optional<FrameAction> idle = FrameAction.find(actions, "idle").filter(FrameAction::isAvailable);
        FrameModelManifest manifest = new FrameModelManifest(SCHEMA_VERSION, packageName, group,
                skinId, skinName, root.resolve(MANIFEST_NAME).toString(), actions,
                budgetExceeded ? List.of("解码缓存预算超限") : List.of());
        entry.animation = manifest;

        Optional<FrameRef> preview = idle.flatMap(action -> action.frames().stream().findFirst());
        if (preview.isEmpty())
        {
            preview = actions.stream()
                    .filter(FrameAction::isAvailable)
                    .flatMap(action -> action.frames().stream())
                    .findFirst();
        }
        entry.previewImage = preview.map(FrameRef::file).orElse(null);

        if (!idle.isPresent())
        {
            String reason = FrameAction.find(actions, "idle")
                    .map(action -> "idle 动作不可用：" + action.error())
                    .orElse("缺少 idle 动作");
            entry.loadable = preview.isPresent();
            entry.capability = entry.loadable
                    ? ModelEntry.CAPABILITY_STATIC_PREVIEW : ModelEntry.CAPABILITY_NONE;
            entry.validationNote = reason + "；不能作为动画皮肤"
                    + (entry.loadable ? "，仅可静态预览首帧" : "");
            entry.animationNote = "不可播放：" + reason;
            entry.animation = null;
            failures.add(entry.displayLabel() + "：" + entry.validationNote);
        }
        else if (budgetExceeded)
        {
            entry.loadable = preview.isPresent();
            entry.capability = entry.loadable
                    ? ModelEntry.CAPABILITY_STATIC_PREVIEW : ModelEntry.CAPABILITY_NONE;
            entry.validationNote = "解码缓存预算超限；不能作为动画皮肤";
            entry.animationNote = "不可播放：解码缓存预算超限";
            entry.animation = null;
        }
        else
        {
            entry.loadable = true;
            entry.capability = ModelEntry.CAPABILITY_ANIMATION;
            entry.validationNote = "动画可播放";
            entry.animationNote = "JavaFX 逐帧动画：可用动作 " + manifest.availableActionNames();
            if (!actionErrors.isEmpty())
            {
                entry.animationNote += "；坏动作 " + actionErrors;
            }
        }
        entry.frameFiles = actions.stream()
                .flatMap(action -> action.frames().stream())
                .map(FrameRef::file)
                .distinct()
                .toList();
        for (String actionError : actionErrors)
        {
            failures.add(entry.displayLabel() + "：" + actionError);
        }
        return entry;
    }

    private FrameAction readAction(
            Path root,
            String actionName,
            JsonNode node,
            Map<Path, ImageInfo> imageCache,
            Set<Path> countedFiles,
            long[] totals,
            List<String> failures,
            List<String> diagnostics)
    {
        if (actionName == null || actionName.isBlank())
        {
            return FrameAction.rejected(actionName, "动作名为空");
        }
        if (node == null || !node.isObject())
        {
            return FrameAction.rejected(actionName, "动作条目必须是对象");
        }
        JsonNode fpsNode = node.get("fps");
        if (fpsNode == null || !fpsNode.isInt())
        {
            return FrameAction.rejected(actionName, "fps 必须是整数");
        }
        int fps = fpsNode.asInt();
        if (fps < 1 || fps > MAX_FPS)
        {
            return FrameAction.rejected(actionName, "fps 必须在 1-" + MAX_FPS + " 之间");
        }
        JsonNode loopNode = node.get("loop");
        if (loopNode == null || !loopNode.isBoolean())
        {
            return FrameAction.rejected(actionName, "loop 必须是布尔值");
        }
        boolean declaredLoop = loopNode.asBoolean();
        boolean loop = FrameAction.canonicalLoop(actionName);
        if (declaredLoop != loop)
        {
            diagnostics.add(actionName + "：loop 规范化为 " + loop
                    + (loop ? "（idle/work 必须循环）" : "（其余动作单次播放）"));
        }
        JsonNode anchor = node.get("anchor");
        if (anchor == null || !anchor.isObject())
        {
            return FrameAction.rejected(actionName, "缺少 anchor {x,y}");
        }
        JsonNode anchorX = anchor.get("x");
        JsonNode anchorY = anchor.get("y");
        if (anchorX == null || !anchorX.isInt() || anchorY == null || !anchorY.isInt()
                || anchorX.asInt() < 0 || anchorY.asInt() < 0)
        {
            return FrameAction.rejected(actionName, "anchor 必须是帧内非负整数像素坐标");
        }
        JsonNode framesNode = node.get("frames");
        if (framesNode == null || !framesNode.isArray())
        {
            return FrameAction.rejected(actionName, "frames 必须是数组");
        }
        if (framesNode.size() < 1 || framesNode.size() > MAX_FRAMES_PER_ACTION)
        {
            return FrameAction.rejected(actionName,
                    "帧数必须在 1-" + MAX_FRAMES_PER_ACTION + " 之间");
        }
        List<FrameRef> frames = new ArrayList<>();
        int frameWidth = -1;
        int frameHeight = -1;
        for (JsonNode frameNode : framesNode)
        {
            if (frameNode == null || !frameNode.isObject())
            {
                return FrameAction.rejected(actionName, "帧条目必须是对象");
            }
            String file = text(frameNode, "file", null);
            if (file == null || file.isBlank())
            {
                return FrameAction.rejected(actionName, "帧缺少 file");
            }
            Path filePath;
            try
            {
                filePath = resolveInside(root, file);
            }
            catch (ModelImportException exception)
            {
                return FrameAction.rejected(actionName, "帧路径被拒绝：" + file);
            }
            if (Files.isSymbolicLink(filePath) || isReparsePoint(filePath))
            {
                return FrameAction.rejected(actionName, "帧是符号链接或重解析点：" + file);
            }
            if (!Files.isRegularFile(filePath, LinkOption.NOFOLLOW_LINKS))
            {
                return FrameAction.rejected(actionName, "缺少 PNG：" + file);
            }
            try
            {
                countFile(filePath, countedFiles, totals);
            }
            catch (ModelImportException exception)
            {
                return FrameAction.rejected(actionName, exception.getMessage());
            }
            ImageInfo image = imageCache.get(filePath);
            if (image == null)
            {
                try
                {
                    image = decode(filePath);
                }
                catch (Exception exception)
                {
                    return FrameAction.rejected(actionName, "PNG 读取失败：" + file);
                }
                if (image.width > MAX_PNG_EDGE || image.height > MAX_PNG_EDGE)
                {
                    return FrameAction.rejected(actionName,
                            "PNG 边长超过 " + MAX_PNG_EDGE + " px：" + file);
                }
                imageCache.put(filePath, image);
            }
            boolean atlas = frameNode.has("x") || frameNode.has("y")
                    || frameNode.has("width") || frameNode.has("height");
            int x;
            int y;
            int width;
            int height;
            if (atlas)
            {
                Integer declaredX = integer(frameNode, "x");
                Integer declaredY = integer(frameNode, "y");
                Integer declaredWidth = integer(frameNode, "width");
                Integer declaredHeight = integer(frameNode, "height");
                if (declaredX == null || declaredY == null || declaredWidth == null
                        || declaredHeight == null)
                {
                    return FrameAction.rejected(actionName,
                            "图集帧必须同时提供整数 x/y/width/height");
                }
                x = declaredX;
                y = declaredY;
                width = declaredWidth;
                height = declaredHeight;
                if (x < 0 || y < 0 || width <= 0 || height <= 0)
                {
                    return FrameAction.rejected(actionName, "图集帧坐标或尺寸无效");
                }
                if ((long) x + width > image.width || (long) y + height > image.height)
                {
                    return FrameAction.rejected(actionName,
                            "图集帧区域超出图片：" + file);
                }
            }
            else
            {
                x = 0;
                y = 0;
                width = image.width;
                height = image.height;
            }
            if (frameWidth < 0)
            {
                frameWidth = width;
                frameHeight = height;
            }
            else if (frameWidth != width || frameHeight != height)
            {
                return FrameAction.rejected(actionName,
                        "同一动作内帧尺寸不一致（" + frameWidth + "x" + frameHeight
                                + " vs " + width + "x" + height + "）");
            }
            frames.add(new FrameRef(filePath.toString(), x, y, width, height));
        }
        if (anchorX.asInt() > frameWidth || anchorY.asInt() > frameHeight)
        {
            return FrameAction.rejected(actionName,
                    "anchor 必须位于帧内（帧 " + frameWidth + "x" + frameHeight + "）");
        }
        return new FrameAction(actionName, fps, loop, anchorX.asInt(), anchorY.asInt(), frames, null);
    }

    private void countFile(Path file, Set<Path> countedFiles, long[] totals)
            throws ModelImportException
    {
        if (!countedFiles.add(file))
        {
            return;
        }
        totals[0]++;
        if (totals[0] > MAX_FILES)
        {
            throw new ModelImportException("引用文件数超过限制", List.of());
        }
        try
        {
            long size = Files.size(file);
            if (size > MAX_FILE_BYTES)
            {
                throw new ModelImportException("单文件超过 64 MiB：" + file.getFileName(), List.of());
            }
            totals[1] += size;
            if (totals[1] > MAX_TOTAL_BYTES)
            {
                throw new ModelImportException("引用资源总量超过 512 MiB", List.of());
            }
        }
        catch (IOException exception)
        {
            throw new ModelImportException("无法读取文件大小：" + file.getFileName(), List.of());
        }
    }

    private ImageInfo decode(Path file) throws IOException
    {
        BufferedImage image = ImageIO.read(file.toFile());
        if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0)
        {
            throw new IOException("unsupported png");
        }
        return new ImageInfo(image.getWidth(), image.getHeight());
    }

    private boolean isReparsePoint(Path file)
    {
        try
        {
            java.nio.file.attribute.DosFileAttributes attributes = Files.readAttributes(file,
                    java.nio.file.attribute.DosFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isOther();
        }
        catch (Exception exception)
        {
            return false;
        }
    }

    private Path resolveInside(Path base, String value) throws ModelImportException
    {
        String normalizedValue = value.replace('\\', '/');
        if (normalizedValue.isBlank() || normalizedValue.startsWith("/")
                || normalizedValue.startsWith("~") || DRIVE.matcher(normalizedValue).matches()
                || normalizedValue.contains("\u0000"))
        {
            throw new ModelImportException("绝对路径不允许", List.of());
        }
        for (String segment : normalizedValue.split("/"))
        {
            if (segment.equals(".."))
            {
                throw new ModelImportException("路径越界", List.of());
            }
        }
        Path resolved = base.resolve(normalizedValue).normalize();
        if (!resolved.startsWith(base.toAbsolutePath().normalize()))
        {
            throw new ModelImportException("路径越界", List.of());
        }
        return resolved;
    }

    private String normalizeKey(String value)
    {
        return value.replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    private static Integer integer(JsonNode node, String field)
    {
        JsonNode value = node.get(field);
        return value != null && value.isInt() ? value.asInt() : null;
    }

    private static String text(JsonNode node, String field, String fallback)
    {
        if (node == null || !node.isObject())
        {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull())
        {
            return fallback;
        }
        return value.asText(fallback);
    }

    private record ImageInfo(int width, int height)
    {
    }
}
