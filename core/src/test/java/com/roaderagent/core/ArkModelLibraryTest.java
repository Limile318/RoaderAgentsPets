package com.roaderagent.core;

import com.roaderagent.core.model.ArkModelLibrary;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportException;
import com.roaderagent.core.model.ModelImportReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Model importer tests use generated fixtures only; no ArkPets or Spine assets are bundled.
 */
class ArkModelLibraryTest
{
    @TempDir
    Path temporary;

    private void png(Path path) throws IOException
    {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(image, "png", path.toFile());
    }

    private void validModel(Path root, String name, String skeletonVersion, boolean includeTexture)
            throws IOException
    {
        Path directory = root.resolve(name);
        Files.createDirectories(directory);
        if (includeTexture)
        {
            png(directory.resolve("page1.png"));
            png(directory.resolve("page2.png"));
        }
        Files.writeString(directory.resolve("char.atlas"), """
                page1.png
                size: 64,64
                format: RGBA8888
                filter: Linear,Linear
                repeat: none
                head
                  rotate: false
                  bounds: 0,0,32,32

                page2.png
                size: 64,64
                format: RGBA8888
                head2
                  rotate: false
                  bounds: 0,0,16,16
                """, StandardCharsets.UTF_8);
        Files.write(directory.resolve("char.skel"),
                ("hash" + skeletonVersion + "      ").getBytes(StandardCharsets.ISO_8859_1));
    }

    @Test
    void importsValidAndBrokenSkinsIndependently() throws Exception
    {
        Path library = temporary.resolve("library");
        Files.createDirectories(library);
        validModel(library, "good", "3.8.99", true);
        validModel(library, "missing-texture", "3.8.99", false);
        Files.createDirectories(library.resolve("bad-version"));
        Files.writeString(library.resolve("bad-version/char.atlas"), "missing.png\nsize: 10,10\n",
                StandardCharsets.UTF_8);
        Files.write(library.resolve("bad-version/char.skel"),
                "hash4.1.0".getBytes(StandardCharsets.ISO_8859_1));
        Files.writeString(library.resolve("models_data.json"), """
                {
                  "models": [
                    {"name":"Good","group":"基建","directory":"good",
                     "skins":[{"name":"默认","atlas":"char.atlas","skeleton":"char.skel"}]},
                    {"name":"Missing","group":"立绘","directory":"missing-texture",
                     "skins":[{"name":"默认","atlas":"char.atlas","skeleton":"char.skel"}]},
                    {"name":"VersionBad","group":"敌方","directory":"bad-version",
                     "skins":[{"name":"默认","atlas":"char.atlas","skeleton":"char.skel"}]}
                  ]
                }
                """, StandardCharsets.UTF_8);

        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        ModelImportReport report = importer.scanDirectory(library, "test");
        assertEquals(3, report.scannedCount);
        assertEquals(1, report.loadableCount);
        assertEquals(2, report.failures.size());

        ModelEntry good = report.entries.stream()
                .filter(entry -> entry.displayName.equals("Good")).findFirst().orElseThrow();
        assertTrue(good.loadable);
        assertEquals(2, good.textureFiles.size(), "multi-page atlas is retained");
        assertNotNull(good.previewImage);
        assertTrue(good.animationNote.contains("动画不可用"));
        assertTrue(importer.preview(good).isPresent());
        assertFalse(importer.preview(good).orElseThrow().animationAvailable());

        ModelEntry missing = report.entries.stream()
                .filter(entry -> entry.displayName.equals("Missing")).findFirst().orElseThrow();
        assertFalse(missing.loadable);
        assertTrue(missing.validationNote.contains("缺少贴图"));

        ModelEntry badVersion = report.entries.stream()
                .filter(entry -> entry.displayName.equals("VersionBad")).findFirst().orElseThrow();
        assertFalse(badVersion.loadable);
        assertTrue(badVersion.validationNote.contains("3.8"));
    }

    @Test
    void singleModelFolderIsScannedWhenSelectedDirectly() throws Exception
    {
        validModel(temporary, "single", "3.8.99", true);
        Path model = temporary.resolve("single");
        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        ModelImportReport report = importer.scanDirectory(model, "test");
        assertEquals(1, report.scannedCount);
        assertEquals(1, report.loadableCount);
        assertEquals("single", report.entries.get(0).displayName);
    }

    @Test
    void zipImportExtractsAndKeepsSkinsAndGroups() throws Exception
    {
        Path zip = temporary.resolve("models.zip");
        Path stage = temporary.resolve("stage");
        validModel(stage, "hero", "3.8.99", true);
        Files.writeString(stage.resolve("models_data.json"), """
                {"models":[{"name":"Hero","group":"基建","directory":"hero",
                  "skins":[{"name":"皮肤A","atlas":"char.atlas","skeleton":"char.skel"},
                           {"name":"皮肤B","atlas":"char.atlas","skeleton":"char.skel"}]}]}
                """, StandardCharsets.UTF_8);
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip)))
        {
            try (var stream = Files.walk(stage))
            {
                for (Path path : stream.filter(Files::isRegularFile).toList())
                {
                    String name = stage.relativize(path).toString().replace('\\', '/');
                    output.putNextEntry(new ZipEntry(name));
                    output.write(Files.readAllBytes(path));
                    output.closeEntry();
                }
            }
        }
        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        ModelImportReport report = importer.importPath(zip);
        assertEquals(2, report.loadableCount);
        assertTrue(report.entries.stream().allMatch(entry -> entry.group.equals("基建")));
        assertTrue(report.entries.stream().anyMatch(entry -> entry.skin.equals("皮肤A")));
        assertTrue(report.entries.stream().anyMatch(entry -> entry.skin.equals("皮肤B")));
    }

    @Test
    void importsActualArkPetsDataSchema() throws Exception
    {
        Path library = temporary.resolve("ark-library");
        Path model = library.resolve("models/my_model");
        Files.createDirectories(model);
        png(model.resolve("mymodel1.png"));
        png(model.resolve("mymodel2.png"));
        Files.writeString(model.resolve("mymodel.atlas"), """
                mymodel1.png
                size: 64,64
                format: RGBA8888
                head
                  bounds: 0,0,32,32

                mymodel2.png
                size: 64,64
                format: RGBA8888
                head2
                  bounds: 0,0,16,16
                """, StandardCharsets.UTF_8);
        Files.write(model.resolve("mymodel.skel"),
                "hash3.8.99".getBytes(StandardCharsets.ISO_8859_1));
        Files.writeString(library.resolve("models_data.json"), """
                {
                  "storageDirectory": {"Operator": "models"},
                  "sortTags": {"Operator": "Operator"},
                  "data": {
                    "my_model": {
                      "type": "Operator",
                      "style": "BuildingDefault",
                      "name": "My Model",
                      "skinGroupName": "Default Outfit",
                      "assetList": {
                        ".atlas": "mymodel.atlas",
                        ".png": ["mymodel1.png", "mymodel2.png"],
                        ".skel": "mymodel.skel"
                      }
                    }
                  }
                }
                """, StandardCharsets.UTF_8);
        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        ModelImportReport report = importer.scanDirectory(library, "test");
        assertEquals(1, report.scannedCount);
        assertEquals(1, report.loadableCount);
        ModelEntry entry = report.entries.get(0);
        assertEquals("My Model", entry.displayName);
        assertEquals("Operator", entry.group);
        assertEquals("Default Outfit", entry.skin);
        assertEquals(2, entry.textureFiles.size());
    }

    @Test
    void zipSlipIsRejected() throws Exception
    {
        Path zip = temporary.resolve("evil.zip");
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip)))
        {
            output.putNextEntry(new ZipEntry("../escape.txt"));
            output.write("bad".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        assertThrows(ModelImportException.class, () -> importer.importPath(zip));
    }

    @Test
    void missingSkeletonIsReportedNotGuessed() throws Exception
    {
        Path library = temporary.resolve("atlas-only");
        Files.createDirectories(library.resolve("atlas-only"));
        png(library.resolve("atlas-only/page.png"));
        Files.writeString(library.resolve("atlas-only/char.atlas"), "page.png\nsize: 64,64\n",
                StandardCharsets.UTF_8);
        ArkModelLibrary importer = new ArkModelLibrary(temporary.resolve("index"));
        ModelImportReport report = importer.scanDirectory(library, "test");
        assertEquals(1, report.scannedCount);
        assertEquals(0, report.loadableCount);
        assertTrue(report.failures.get(0).contains("骨骼"));
    }
}
