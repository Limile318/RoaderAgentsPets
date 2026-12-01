package com.roaderagent.core.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.util.Ids;
import com.roaderagent.core.util.Json;
import com.roaderagent.core.util.TextSanitizer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Imports ArkPets-compatible model directories and zip archives. The implementation follows
 * the documented {@code models_data.json} / atlas / png / skel layout only; no ArkPets source
 * or model assets are bundled. Validation is per entry so a broken skin cannot hide others.
 */
public final class ArkModelLibrary
{
    public static final int MAX_FILES = 20000;
    public static final long MAX_TOTAL_BYTES = 512L * 1024L * 1024L;
    public static final long MAX_FILE_BYTES = 64L * 1024L * 1024L;
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:.*");
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.\\d+)?");

    private final Path libraryRoot;
    private final FrameModelLibrary frameLibrary = new FrameModelLibrary();

    public ArkModelLibrary(Path libraryRoot)
    {
        this.libraryRoot = libraryRoot.toAbsolutePath().normalize();
    }

    /**
     * Imports a directory or zip selected by the user.
     *
     * @param selected source directory or zip
     * @return scan report
     * @throws ModelImportException when the archive violates limits or escapes its root
     * @throws IOException when reading fails
     */
    public ModelImportReport importPath(Path selected) throws ModelImportException, IOException
    {
        Path source = selected.toAbsolutePath().normalize();
        if (!Files.exists(source))
        {
            throw new ModelImportException("路径不存在", List.of(source.toString()));
        }
        if (Files.isDirectory(source, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        {
            if (frameLibrary.hasManifest(source))
            {
                return frameLibrary.scan(source, "目录", source.toString());
            }
            if (frameLibrary.hasAtlasManifest(source))
            {
                return frameLibrary.importAtlasDirectory(source, libraryRoot, "目录");
            }
            return scanDirectory(source, "目录", source);
        }
        String lower = source.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json"))
        {
            FrameModelLibrary.AtlasResult result = frameLibrary.importAtlasManifest(source,
                    libraryRoot, source.getParent());
            List<String> diagnostics = new ArrayList<>(result.diagnostics());
            diagnostics.add(0, "来源：JSON 清单；已复制到受管模型目录");
            return new ModelImportReport(source.toString(), 1,
                    result.entry().loadable ? 1 : 0, List.of(result.entry()),
                    new ArrayList<>(result.failures()), diagnostics);
        }
        if (lower.endsWith(".zip"))
        {
            Path target = libraryRoot.resolve("imports").resolve(Ids.random("model")).normalize();
            Files.createDirectories(target);
            extractZip(source, target);
            ModelImportReport report = scanDirectory(target, "ZIP", source);
            report.importDiagnostics.add(0, "已解压到 " + target);
            return report;
        }
        throw new ModelImportException("仅支持目录、.json 清单或 .zip 模型库", List.of(source.toString()));
    }

    /**
     * Scans an already extracted or user-owned directory.
     *
     * @param root library root
     * @param sourceLabel source description
     * @return report
     * @throws IOException when reading fails
     */
    public ModelImportReport scanDirectory(Path root, String sourceLabel) throws IOException
    {
        return scanDirectory(root, sourceLabel, root);
    }

    /**
     * Scans a directory using a stable source key for frame packages.
     *
     * @param root library root
     * @param sourceLabel source description
     * @param sourceKey normalized source path used for stable frame-package keys
     * @return report
     * @throws IOException when reading fails
     */
    public ModelImportReport scanDirectory(Path root, String sourceLabel, Path sourceKey)
            throws IOException
    {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        List<ModelEntry> entries = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        int scanned = 0;

        // v2.0 frame packages are recognized by their root manifest. The legacy importer and the
        // frame importer share the same limits and report shape but never guess one format from
        // the other's files.
        if (frameLibrary.hasManifest(normalizedRoot))
        {
            Path keySource = sourceKey == null ? normalizedRoot : sourceKey;
            return frameLibrary.scan(normalizedRoot, sourceLabel, keySource.toString());
        }
        // v2.8 atlas manifests use the same validation and limits but copy into the managed
        // model root only for direct imports. ZIP contents are already inside that root.
        if (frameLibrary.hasAtlasManifest(normalizedRoot))
        {
            return frameLibrary.importAtlasDirectory(normalizedRoot, libraryRoot, sourceLabel);
        }

        Path indexFile = normalizedRoot.resolve("models_data.json");
        boolean usedIndex = false;
        if (Files.isRegularFile(indexFile, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        {
            try
            {
                JsonNode index = Json.mapper().readTree(Files.readString(indexFile, StandardCharsets.UTF_8));
                JsonNode arkData = index.isObject() ? index.get("data") : null;
                if (arkData != null && (arkData.isObject() || arkData.isArray()))
                {
                    usedIndex = true;
                    scanned += scanArkData(normalizedRoot, index, arkData, entries, failures, keys);
                }
                else
                {
                    JsonNode models = index;
                    if (index.isObject())
                    {
                        models = firstArray(index, "models", "characters", "items");
                    }
                    if (models == null || !models.isArray())
                    {
                        diagnostics.add("models_data.json 未包含模型数组，已改为目录扫描");
                    }
                    else
                    {
                        usedIndex = true;
                        for (JsonNode model : models)
                        {
                            scanned += scanIndexEntry(normalizedRoot, model, entries, failures, keys);
                        }
                    }
                }
            }
            catch (Exception exception)
            {
                diagnostics.add("models_data.json 解析失败，已改为目录扫描：" + exception.getClass().getSimpleName());
            }
        }
        if (!usedIndex || entries.isEmpty())
        {
            scanned += scanImplicit(normalizedRoot, entries, failures, keys);
        }

        entries.sort(Comparator.comparing(ModelEntry::displayLabel));
        int loadable = (int) entries.stream().filter(entry -> entry.loadable).count();
        ModelImportReport report = new ModelImportReport(normalizedRoot.toString(), scanned, loadable,
                entries, failures, diagnostics);
        report.importDiagnostics.add(0, "来源：" + sourceLabel
                + "；未随包分发任何第三方模型或 Spine 运行库");
        return report;
    }

    private JsonNode firstArray(JsonNode root, String... names)
    {
        for (String name : names)
        {
            JsonNode node = root.get(name);
            if (node != null && node.isArray())
            {
                return node;
            }
        }
        return null;
    }

    private int scanArkData(
            Path root,
            JsonNode index,
            JsonNode data,
            List<ModelEntry> entries,
            List<String> failures,
            Set<String> keys)
    {
        JsonNode storage = index.get("storageDirectory");
        int scanned = 0;
        if (data.isObject())
        {
            java.util.Iterator<Map.Entry<String, JsonNode>> iterator = data.fields();
            while (iterator.hasNext())
            {
                Map.Entry<String, JsonNode> entry = iterator.next();
                scanned++;
                scanArkEntry(root, storage, entry.getKey(), entry.getValue(), entries, failures, keys);
            }
        }
        else
        {
            for (JsonNode node : data)
            {
                scanned++;
                String folder = text(node, "folder", text(node, "directory",
                        text(node, "name", "model-" + scanned)));
                scanArkEntry(root, storage, folder, node, entries, failures, keys);
            }
        }
        return scanned;
    }

    private void scanArkEntry(
            Path root,
            JsonNode storage,
            String folder,
            JsonNode model,
            List<ModelEntry> entries,
            List<String> failures,
            Set<String> keys)
    {
        if (model == null || !model.isObject())
        {
            failures.add(folder + "：索引条目不是对象");
            return;
        }
        String type = text(model, "type", null);
        if (type == null)
        {
            failures.add(folder + "：缺少 type 字段");
            return;
        }
        String name = text(model, "name", folder);
        Path directory = resolveArkDirectory(root, storage, type, folder);
        if (directory == null)
        {
            failures.add(name + "：目录越界或无效");
            return;
        }
        if (!Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        {
            failures.add(name + "：模型目录不存在 " + root.relativize(directory));
            return;
        }
        JsonNode assets = model.get("assetList");
        List<String> atlases = new ArrayList<>();
        String skeleton = null;
        if (assets != null && assets.isObject())
        {
            atlases.addAll(strings(assets, ".atlas", "atlas"));
            skeleton = text(assets, ".skel", text(assets, "skeleton", null));
        }
        String skin = text(model, "skinGroupName",
                text(model, "style", text(model, "skin", "默认")));
        SkinSpec spec = new SkinSpec(skin, atlases, skeleton, null);
        entries.add(buildEntry(root, name, type, spec, directory, false, keys, failures));
    }

    private Path resolveArkDirectory(Path root, JsonNode storage, String type, String folder)
    {
        try
        {
            if (folder.contains("..") || folder.startsWith("/") || folder.contains(":"))
            {
                return null;
            }
            List<String> parents = new ArrayList<>();
            if (storage != null && storage.isObject())
            {
                JsonNode mapped = storage.get(type);
                if (mapped != null && mapped.isTextual() && !mapped.asText().isBlank())
                {
                    parents.add(mapped.asText());
                }
            }
            parents.add("");
            parents.add(type);
            parents.add("models");
            for (String parent : parents)
            {
                Path candidate = parent.isBlank()
                        ? root.resolve(folder).normalize()
                        : root.resolve(parent).resolve(folder).normalize();
                if (!candidate.startsWith(root))
                {
                    continue;
                }
                if (Files.isDirectory(candidate, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                {
                    return candidate;
                }
            }
            String firstParent = parents.isEmpty() ? "" : parents.get(0);
            Path fallback = firstParent.isBlank()
                    ? root.resolve(folder).normalize()
                    : root.resolve(firstParent).resolve(folder).normalize();
            return fallback.startsWith(root) ? fallback : null;
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private int scanIndexEntry(
            Path root,
            JsonNode model,
            List<ModelEntry> entries,
            List<String> failures,
            Set<String> keys)
    {
        if (model == null || !model.isObject())
        {
            failures.add("索引条目不是对象，已跳过");
            return 1;
        }
        String name = text(model, "displayName", text(model, "name", "未命名模型"));
        String group = text(model, "groupName", text(model, "group", "未分组"));
        String directoryValue = text(model, "folder", text(model, "directory", text(model, "path", name)));
        Path modelDirectory;
        try
        {
            modelDirectory = resolveInside(root, directoryValue);
        }
        catch (ModelImportException exception)
        {
            failures.add(name + "：目录越界或无效");
            return 1;
        }
        if (!Files.isDirectory(modelDirectory, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        {
            failures.add(name + "：目录不存在 " + directoryValue);
            return 1;
        }

        JsonNode skins = model.get("skins");
        List<SkinSpec> specs = new ArrayList<>();
        if (skins != null && skins.isArray())
        {
            for (JsonNode skin : skins)
            {
                if (skin.isTextual())
                {
                    specs.add(new SkinSpec(skin.asText(), List.of(), null, null));
                }
                else if (skin.isObject())
                {
                    String skinName = text(skin, "name", text(skin, "skin", "默认"));
                    List<String> atlas = strings(skin, "atlas", "atlases");
                    String skeleton = text(skin, "skeleton", text(skin, "skel", null));
                    String skinDirectory = text(skin, "directory", text(skin, "folder", null));
                    specs.add(new SkinSpec(skinName, atlas, skeleton, skinDirectory));
                }
            }
        }
        else if (skins != null && skins.isObject())
        {
            Iterator<Map.Entry<String, JsonNode>> iterator = skins.fields();
            while (iterator.hasNext())
            {
                Map.Entry<String, JsonNode> entry = iterator.next();
                JsonNode value = entry.getValue();
                List<String> atlas = strings(value, "atlas", "atlases");
                String skeleton = text(value, "skeleton", text(value, "skel", null));
                String skinDirectory = text(value, "directory", text(value, "folder", null));
                specs.add(new SkinSpec(entry.getKey(), atlas, skeleton, skinDirectory));
            }
        }
        if (specs.isEmpty())
        {
            specs.add(new SkinSpec("默认", List.of(), null, null));
        }
        for (SkinSpec spec : specs)
        {
            Path skinDirectory = modelDirectory;
            if (spec.directory != null)
            {
                try
                {
                    skinDirectory = resolveInside(root, spec.directory);
                }
                catch (ModelImportException exception)
                {
                    failures.add(name + " / " + spec.name + "：皮肤目录越界");
                    continue;
                }
            }
            entries.add(buildEntry(root, name, group, spec, skinDirectory, false, keys, failures));
        }
        return Math.max(1, specs.size());
    }

    private int scanImplicit(Path root, List<ModelEntry> entries, List<String> failures, Set<String> keys)
    {
        List<Path> directories = new ArrayList<>();
        try (Stream<Path> stream = Files.list(root))
        {
            stream.filter(path -> Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> !path.getFileName().toString().equals("imports"))
                    .filter(path -> !frameLibrary.hasManifest(path))
                    .forEach(directories::add);
        }
        catch (IOException exception)
        {
            failures.add("无法列出目录：" + exception.getClass().getSimpleName());
            return 0;
        }
        // A user may select a single model folder, or a zip whose files sit at the archive root.
        if (!listFiles(root, ".atlas").isEmpty())
        {
            directories.add(root);
        }
        int scanned = 0;
        for (Path directory : directories)
        {
            List<Path> atlases = listFiles(directory, ".atlas");
            if (atlases.isEmpty())
            {
                continue;
            }
            String name = directory.getFileName() == null
                    ? directory.toString() : directory.getFileName().toString();
            for (Path atlas : atlases)
            {
                scanned++;
                String skin = stripExtension(atlas.getFileName().toString());
                SkinSpec spec = new SkinSpec(skin, List.of(atlas.getFileName().toString()), null, null);
                entries.add(buildEntry(root, name, "未分组", spec, directory, true, keys, failures));
            }
        }
        return scanned;
    }

    private ModelEntry buildEntry(
            Path root,
            String name,
            String group,
            SkinSpec spec,
            Path directory,
            boolean implicit,
            Set<String> keys,
            List<String> failures)
    {
        ModelEntry entry = new ModelEntry();
        entry.displayName = TextSanitizer.singleLine(name, 120);
        entry.group = TextSanitizer.singleLine(group, 80);
        entry.skin = TextSanitizer.singleLine(spec.name, 80);
        entry.directory = directory.toString();
        entry.source = "用户导入";
        entry.licenseNote = "用户自备模型；未随 RoaderAgent 分发，请自行确认素材授权";
        entry.implicit = implicit;
        entry.importedAt = Instant.now();
        entry.format = ModelEntry.FORMAT_ARKPETS;
        String baseKey = root.relativize(directory).toString().replace('\\', '/') + "#" + entry.skin;
        entry.key = uniqueKey(baseKey, keys);

        List<String> validation = new ArrayList<>();
        List<Path> atlasFiles = new ArrayList<>();
        for (String atlasName : spec.atlas)
        {
            try
            {
                Path path = resolveInside(directory, atlasName);
                if (Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                {
                    atlasFiles.add(path);
                }
                else
                {
                    validation.add("缺少图集：" + atlasName);
                }
            }
            catch (ModelImportException exception)
            {
                validation.add("图集路径越界：" + atlasName);
            }
        }
        if (atlasFiles.isEmpty())
        {
            atlasFiles.addAll(listFiles(directory, ".atlas"));
        }
        if (atlasFiles.isEmpty())
        {
            validation.add("缺少 .atlas 图集");
        }
        entry.atlasFiles = atlasFiles.stream().map(Path::toString).toList();

        Path skeleton = null;
        if (spec.skeleton != null)
        {
            try
            {
                Path candidate = resolveInside(directory, spec.skeleton);
                if (Files.isRegularFile(candidate, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                {
                    skeleton = candidate;
                }
                else
                {
                    validation.add("缺少骨骼：" + spec.skeleton);
                }
            }
            catch (ModelImportException exception)
            {
                validation.add("骨骼路径越界：" + spec.skeleton);
            }
        }
        if (skeleton == null)
        {
            List<Path> skeletons = listFiles(directory, ".skel");
            skeletons.addAll(listFiles(directory, ".json"));
            skeleton = skeletons.stream()
                    .filter(path -> !path.getFileName().toString().equals("models_data.json"))
                    .findFirst()
                    .orElse(null);
        }
        if (skeleton == null)
        {
            validation.add("缺少 Spine 骨骼文件（.skel）");
        }
        else
        {
            entry.skeletonFile = skeleton.toString();
            validation.addAll(validateSkeleton(skeleton));
        }

        List<String> pages = new ArrayList<>();
        for (Path atlas : atlasFiles)
        {
            AtlasInfo info = parseAtlas(atlas, root);
            validation.addAll(info.errors);
            pages.addAll(info.pages);
        }
        entry.textureFiles = pages;
        if (pages.isEmpty() && !atlasFiles.isEmpty())
        {
            validation.add("图集未引用贴图");
        }
        for (String page : pages)
        {
            Path pagePath = Path.of(page);
            if (!Files.isRegularFile(pagePath, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            {
                validation.add("缺少贴图：" + pagePath.getFileName());
            }
        }
        if (!pages.isEmpty())
        {
            entry.previewImage = pages.get(0);
        }
        entry.loadable = validation.isEmpty();
        entry.validationNote = validation.isEmpty() ? "静态预览可用" : String.join("；", validation);
        entry.animationNote = "未集成 Spine 3.8 运行库：仅静态贴图预览，动画不可用";
        entry.capability = entry.loadable
                ? ModelEntry.CAPABILITY_STATIC_PREVIEW : ModelEntry.CAPABILITY_NONE;
        entry.format = ModelEntry.FORMAT_ARKPETS;
        if (!entry.loadable)
        {
            failures.add(entry.displayLabel() + "：" + entry.validationNote);
        }
        return entry;
    }

    private List<String> validateSkeleton(Path skeleton)
    {
        List<String> problems = new ArrayList<>();
        try
        {
            long size = Files.size(skeleton);
            if (size < 8)
            {
                problems.add("骨骼文件为空或损坏");
                return problems;
            }
            byte[] head = new byte[256];
            try (InputStream input = Files.newInputStream(skeleton))
            {
                int read = input.read(head);
                if (read <= 0)
                {
                    problems.add("骨骼文件不可读");
                    return problems;
                }
                String text = new String(head, 0, read, StandardCharsets.ISO_8859_1);
                if (text.stripLeading().startsWith("{"))
                {
                    String full = Files.readString(skeleton, StandardCharsets.UTF_8);
                    JsonNode root = Json.mapper().readTree(full);
                    JsonNode versionNode = root.path("skeleton").path("spine");
                    String version = versionNode.asText("");
                    problems.addAll(checkVersion(version));
                }
                else
                {
                    Matcher matcher = VERSION.matcher(text);
                    String found = null;
                    while (matcher.find())
                    {
                        found = matcher.group();
                        break;
                    }
                    if (found == null)
                    {
                        problems.add("无法识别骨骼版本，按不兼容处理");
                    }
                    else
                    {
                        problems.addAll(checkVersion(found));
                    }
                }
            }
        }
        catch (Exception exception)
        {
            problems.add("骨骼读取失败：" + exception.getClass().getSimpleName());
        }
        return problems;
    }

    private List<String> checkVersion(String version)
    {
        if (version == null || version.isBlank())
        {
            return List.of("骨骼未声明 Spine 版本，按不兼容处理");
        }
        if (!version.startsWith("3.8"))
        {
            return List.of("Spine 版本 " + version + " 不在 3.8 兼容范围");
        }
        return List.of();
    }

    private AtlasInfo parseAtlas(Path atlas, Path root)
    {
        AtlasInfo info = new AtlasInfo();
        try
        {
            List<String> lines = Files.readAllLines(atlas, StandardCharsets.UTF_8);
            Path parent = atlas.getParent();
            for (int index = 0; index < lines.size(); index++)
            {
                String line = lines.get(index).strip();
                if (line.isEmpty() || line.contains(":") || line.startsWith("#"))
                {
                    continue;
                }
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                        || lower.endsWith(".webp"))
                {
                    Path page = parent.resolve(line).normalize();
                    if (!page.startsWith(root))
                    {
                        info.errors.add("图集贴图越界：" + line);
                        continue;
                    }
                    info.pages.add(page.toString());
                    if (!Files.isRegularFile(page, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    {
                        info.errors.add("缺少贴图：" + line);
                    }
                    else
                    {
                        try
                        {
                            BufferedImage image = ImageIO.read(page.toFile());
                            if (image == null)
                            {
                                info.errors.add("贴图格式不受支持：" + line);
                            }
                            else if (image.getWidth() <= 0 || image.getHeight() <= 0)
                            {
                                info.errors.add("贴图尺寸无效：" + line);
                            }
                        }
                        catch (Exception exception)
                        {
                            info.errors.add("贴图读取失败：" + line);
                        }
                    }
                }
            }
            if (info.pages.isEmpty())
            {
                info.errors.add("图集未包含贴图页");
            }
        }
        catch (Exception exception)
        {
            info.errors.add("图集解析失败：" + atlas.getFileName());
        }
        return info;
    }

    private List<Path> listFiles(Path directory, String suffix)
    {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(directory))
        {
            stream.filter(path -> Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(suffix))
                    .sorted()
                    .forEach(files::add);
        }
        catch (IOException exception)
        {
            return files;
        }
        return files;
    }

    private Path resolveInside(Path base, String value) throws ModelImportException
    {
        if (value == null || value.isBlank())
        {
            throw new ModelImportException("空路径", List.of());
        }
        String normalizedValue = value.replace('\\', '/');
        if (normalizedValue.startsWith("/") || normalizedValue.startsWith("~")
                || DRIVE.matcher(normalizedValue).matches() || normalizedValue.contains("\u0000"))
        {
            throw new ModelImportException("绝对路径不允许", List.of(value));
        }
        Path resolved = base.resolve(normalizedValue).normalize();
        if (!resolved.startsWith(base.toAbsolutePath().normalize()))
        {
            throw new ModelImportException("路径越界", List.of(value));
        }
        return resolved;
    }

    private String uniqueKey(String base, Set<String> keys)
    {
        String candidate = base;
        int suffix = 1;
        while (!keys.add(candidate))
        {
            candidate = base + "~" + suffix;
            suffix++;
        }
        return candidate;
    }

    private void extractZip(Path zip, Path target) throws ModelImportException
    {
        List<String> diagnostics = new ArrayList<>();
        int count = 0;
        long total = 0;
        Set<String> seenNames = new HashSet<>();
        try (ZipInputStream input = new ZipInputStream(Files.newInputStream(zip)))
        {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = input.getNextEntry()) != null)
            {
                count++;
                if (count > MAX_FILES)
                {
                    throw new ModelImportException("压缩包文件数超过限制", diagnostics);
                }
                String name = entry.getName().replace('\\', '/');
                if (name.isBlank() || name.startsWith("/") || DRIVE.matcher(name).matches()
                        || name.contains("\u0000"))
                {
                    throw new ModelImportException("压缩包包含非法路径", List.of(name));
                }
                String[] segments = name.split("/");
                for (String segment : segments)
                {
                    if (segment.equals(".."))
                    {
                        throw new ModelImportException("压缩包包含越界路径", List.of(name));
                    }
                }
                if (!seenNames.add(name.toLowerCase(Locale.ROOT)))
                {
                    throw new ModelImportException("压缩包包含重复条目（可能覆盖已有文件）", List.of(name));
                }
                Path output = target.resolve(name).normalize();
                if (!output.startsWith(target))
                {
                    throw new ModelImportException("压缩包路径越界", List.of(name));
                }
                if (entry.isDirectory())
                {
                    Files.createDirectories(output);
                    continue;
                }
                long declaredSize = entry.getSize();
                if (declaredSize > MAX_FILE_BYTES)
                {
                    throw new ModelImportException("单个文件超过大小限制", List.of(name));
                }
                Files.createDirectories(output.getParent());
                long written = 0;
                try (var outputStream = Files.newOutputStream(output))
                {
                    int read;
                    while ((read = input.read(buffer)) > 0)
                    {
                        written += read;
                        total += read;
                        if (written > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES)
                        {
                            throw new ModelImportException("解压后大小超过限制", List.of(name));
                        }
                        outputStream.write(buffer, 0, read);
                    }
                }
            }
        }
        catch (ModelImportException exception)
        {
            throw exception;
        }
        catch (IOException exception)
        {
            throw new ModelImportException("压缩包解压失败：" + exception.getClass().getSimpleName(), diagnostics);
        }
    }

    /**
     * Builds a preview descriptor without loading the model into a renderer.
     *
     * @param entry model entry
     * @return preview information or empty when the entry is not loadable
     */
    public Optional<ModelPreview> preview(ModelEntry entry)
    {
        if (entry == null || !entry.loadable || entry.previewImage == null)
        {
            return Optional.empty();
        }
        return Optional.of(new ModelPreview(entry.previewImage, Math.max(1, entry.textureFiles.size()),
                false, entry.animationNote));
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

    private static List<String> strings(JsonNode node, String... fields)
    {
        List<String> values = new ArrayList<>();
        if (node == null)
        {
            return values;
        }
        for (String field : fields)
        {
            JsonNode value = node.get(field);
            if (value == null || value.isNull())
            {
                continue;
            }
            if (value.isTextual())
            {
                values.add(value.asText());
            }
            else if (value.isArray())
            {
                for (JsonNode item : value)
                {
                    if (item.isTextual())
                    {
                        values.add(item.asText());
                    }
                }
            }
        }
        return values;
    }

    private static String stripExtension(String name)
    {
        int dot = name.lastIndexOf('.');
        return dot <= 0 ? name : name.substring(0, dot);
    }

    private record SkinSpec(String name, List<String> atlas, String skeleton, String directory)
    {
    }

    private static final class AtlasInfo
    {
        private final List<String> pages = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();
    }
}
