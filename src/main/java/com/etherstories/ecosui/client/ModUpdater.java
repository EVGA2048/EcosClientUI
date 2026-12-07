package com.etherstories.ecosui.client;

import com.etherstories.ecosui.EcosUi;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * ECOS UI 自更新：服务端通过 ecos:ui 通道下发新 jar，这里校验后放到暂存目录，并启动一个
 * 只依赖 JDK 的独立 Java 替换器；它等当前 JVM 退出、jar 解锁后替换 mods 里的旧版本。
 * 不替换正在运行的 jar，也不要求玩家手动操作；下一次启动加载新版本。
 */
final class ModUpdater {
    private static final Logger LOG = LoggerFactory.getLogger("ecos-ui");
    private static final Path MODS = FMLPaths.GAMEDIR.get().resolve("mods");
    private static final Path STAGING = MODS.resolve(".ecos-ui-update");
    private static final Path BACKUP = MODS.resolve("modbackup");

    private static boolean scheduled;

    private ModUpdater() {
    }

    static boolean isStaged(String version) {
        return version != null && Files.isRegularFile(STAGING.resolve("ecos-ui-" + version + ".jar.pending"));
    }

    static void stage(byte[] jar, String version, String expectedSha, int expectedSize) throws IOException {
        if (version == null || !version.matches("[0-9A-Za-z._-]{1,40}")) {
            throw new IOException("非法的版本号");
        }
        if (jar == null || jar.length != expectedSize) {
            throw new IOException("更新包大小不匹配");
        }
        String actualSha;
        try {
            actualSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar));
        } catch (Exception e) {
            throw new IOException("无法校验更新包", e);
        }
        if (expectedSha == null || !expectedSha.equalsIgnoreCase(actualSha)) {
            throw new IOException("更新包 SHA-256 不匹配");
        }
        Files.createDirectories(STAGING);
        Path pending = STAGING.resolve("ecos-ui-" + version + ".jar.pending");
        Files.write(pending, jar, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        schedule(pending, version);
    }

    private static void schedule(Path pending, String version) {
        if (scheduled) {
            return;
        }
        try {
            Path current = currentJar();
            if (current == null) {
                LOG.warn("ECOS UI 运行在开发环境，跳过自动替换");
                return;
            }
            Path target = MODS.resolve("ecos-ui-" + version + ".jar");
            Files.createDirectories(BACKUP);
            long pid = ProcessHandle.current().pid();
            launchUpdater(pending, target, pid);
            scheduled = true;
            LOG.info("ECOS UI 自动更新已排队: {} → {}", current.getFileName(), target.getFileName());
        } catch (Throwable t) {
            LOG.warn("ECOS UI 自动替换排队失败", t);
        }
    }

    /**
     * 上次替换被拦截/进程被杀时，pending 还在；下次进服收到同一版本的更新通知时，
     * 重新拉起替换器，避免一直显示“已就绪”却永远不替换。
     */
    static void ensureScheduled(String version) {
        if (scheduled || version == null) {
            return;
        }
        Path pending = STAGING.resolve("ecos-ui-" + version + ".jar.pending");
        if (!Files.isRegularFile(pending)) {
            return;
        }
        try {
            Path current = currentJar();
            if (current == null) {
                return;
            }
            Path target = MODS.resolve("ecos-ui-" + version + ".jar");
            Files.createDirectories(BACKUP);
            launchUpdater(pending, target, ProcessHandle.current().pid());
            scheduled = true;
            LOG.info("ECOS UI 重新排队未完成的替换: {}", pending.getFileName());
        } catch (Throwable t) {
            LOG.warn("ECOS UI 重新排队替换失败", t);
        }
    }

    /**
     * 用游戏同一个 Java 运行时启动替换器。替换器类必须解到目录里再用 -cp 目录启动：
     * 如果直接 -cp 模组 jar/新 jar，替换器 JVM 自己会持有那个 jar，Windows 下就永远
     * 无法把它移走。Windows 用 javaw 避免控制台窗口，不经过 PowerShell/shell。
     */
    private static void launchUpdater(Path pending, Path target, long pid) throws Exception {
        Path classes = STAGING.resolve("classes");
        Path classFile = classes.resolve("dev/ecosui/updater/EcosUpdateMain.class");
        Files.createDirectories(classFile.getParent());
        try (InputStream in = EcosUi.class.getResourceAsStream(
                "/dev/ecosui/updater/EcosUpdateMain.class")) {
            if (in == null) {
                throw new IOException("内嵌更新器类缺失");
            }
            Files.copy(in, classFile, StandardCopyOption.REPLACE_EXISTING);
        }

        String javaHome = System.getProperty("java.home");
        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT).startsWith("windows");
        Path java = Path.of(javaHome, "bin", windows ? "javaw.exe" : "java");
        if (!Files.isExecutable(java)) {
            java = Path.of(javaHome, "bin", windows ? "java.exe" : "java");
        }
        ProcessBuilder builder = new ProcessBuilder(
                java.toString(), "-cp", classes.toString(),
                "dev.ecosui.updater.EcosUpdateMain",
                Long.toString(pid), MODS.toString(), BACKUP.toString(),
                pending.toString(), target.toString());
        builder.directory(STAGING.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.appendTo(STAGING.resolve("update.log").toFile()));
        builder.start();
    }

    private static Path currentJar() {
        try {
            var modFile = net.neoforged.fml.ModList.get().getModFileById(EcosUi.MODID);
            if (modFile != null) {
                Path path = modFile.getFile().getFilePath();
                if (Files.isRegularFile(path) && path.getFileName().toString().endsWith(".jar")) {
                    return path.toAbsolutePath().normalize();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            URI location = EcosUi.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            Path path = Paths.get(location);
            if (!Files.isRegularFile(path) || !path.getFileName().toString().endsWith(".jar")) {
                return null;
            }
            return path.toAbsolutePath().normalize();
        } catch (Throwable t) {
            return null;
        }
    }

}
