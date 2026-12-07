package dev.ecosui.updater;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 独立的小型替换器：由 ECOS UI 在下载完新 jar 后，用同一个 Java 运行时启动。
 * 只做三件事：等游戏进程退出、把 mods 里的旧 ecos-ui jar 移到 modbackup、
 * 把 pending 改名为正式 jar。只用 JDK 类，不弹窗、不调用 PowerShell/shell。
 *
 * <p>参数：pid modsDir backupDir pendingPath targetPath
 */
public final class EcosUpdateMain {
    private EcosUpdateMain() {
    }

    public static void main(String[] args) {
        if (args.length < 5) {
            return;
        }
        long pid;
        try {
            pid = Long.parseLong(args[0]);
        } catch (NumberFormatException e) {
            return;
        }
        Path mods = Path.of(args[1]);
        Path backup = Path.of(args[2]);
        Path pending = Path.of(args[3]);
        Path target = Path.of(args[4]);
        Path log = pending.getParent() == null ? null : pending.getParent().resolve("update.log");
        log(log, "waiting for pid " + pid);
        waitForExit(pid);
        sleep(2000);

        for (int attempt = 0; attempt < 120; attempt++) {
            List<Path> jars = listEcosJars(mods);
            if (jars.isEmpty()) {
                break;
            }
            boolean moved = false;
            for (Path jar : jars) {
                try {
                    Files.createDirectories(backup);
                    Files.move(jar, backup.resolve(jar.getFileName() + ".bak_update"),
                            StandardCopyOption.REPLACE_EXISTING);
                    moved = true;
                    log(log, "backed up " + jar.getFileName());
                } catch (Exception ignored) {
                }
            }
            if (!moved) {
                sleep(1000);
            }
        }

        boolean replaced = false;
        for (int attempt = 0; attempt < 120; attempt++) {
            try {
                Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
                replaced = true;
                break;
            } catch (Exception e) {
                sleep(1000);
            }
        }
        log(log, replaced ? "installed " + target.getFileName() : "failed to install " + pending.getFileName());
    }

    private static void waitForExit(long pid) {
        while (true) {
            ProcessHandle handle = ProcessHandle.of(pid).orElse(null);
            if (handle == null || !handle.isAlive()) {
                return;
            }
            sleep(1000);
        }
    }

    private static List<Path> listEcosJars(Path mods) {
        List<Path> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(mods, "ecos-ui-*.jar")) {
            for (Path path : stream) {
                if (Files.isRegularFile(path)) {
                    result.add(path);
                }
            }
        } catch (IOException ignored) {
        }
        return result;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void log(Path log, String text) {
        if (log == null) {
            return;
        }
        try {
            Files.writeString(log, "[" + LocalTime.now() + "] " + text + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }
}
