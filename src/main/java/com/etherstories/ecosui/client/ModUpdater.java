package com.etherstories.ecosui.client;

import com.etherstories.ecosui.EcosUi;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

/**
 * ECOS UI 自更新：服务端通过 ecos:ui 通道下发新 jar，这里校验后放到暂存目录，并启动一个
 * 等待当前 JVM 退出的独立脚本，在游戏完全关闭、jar 不再被锁定时替换 mods 里的旧版本。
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
            Path backup = BACKUP.resolve(current.getFileName() + ".bak_update");
            long pid = ProcessHandle.current().pid();
            boolean windows = System.getProperty("os.name", "")
                    .toLowerCase(Locale.ROOT).startsWith("windows");
            String scriptName = windows ? "apply-update.ps1" : "apply-update.sh";
            Path script = STAGING.resolve(scriptName);
            Files.writeString(script, windows
                    ? windowsScript(backup, pending, target, pid)
                    : unixScript(backup, pending, target, pid), StandardCharsets.UTF_8);

            ProcessBuilder builder;
            if (windows) {
                String root = System.getenv("SystemRoot");
                if (root == null || root.isBlank()) root = "C:\\Windows";
                builder = new ProcessBuilder(root + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe",
                        "-NoProfile", "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass",
                        "-File", script.toString());
            } else if (Files.isExecutable(Path.of("/usr/bin/setsid"))) {
                builder = new ProcessBuilder("/usr/bin/setsid", "/bin/sh", script.toString());
            } else if (Files.isExecutable(Path.of("/usr/bin/nohup"))) {
                builder = new ProcessBuilder("/usr/bin/nohup", "/bin/sh", script.toString());
            } else {
                builder = new ProcessBuilder("/bin/sh", script.toString());
            }
            builder.directory(STAGING.toFile());
            builder.redirectErrorStream(true);
            builder.redirectOutput(ProcessBuilder.Redirect.appendTo(STAGING.resolve("update.log").toFile()));
            builder.start();
            scheduled = true;
            LOG.info("ECOS UI 自动更新已排队: {} → {}", current.getFileName(), target.getFileName());
        } catch (Throwable t) {
            LOG.warn("ECOS UI 自动替换排队失败", t);
        }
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

    private static String windowsScript(Path backup, Path pending, Path target, long pid) {
        String mods = ps(MODS.toString());
        String backupDir = ps(backup.toString());
        String p = ps(pending.toString());
        String t = ps(target.toString());
        return "$ErrorActionPreference = 'SilentlyContinue'\n"
                + "Wait-Process -Id " + pid + " -Timeout 86400\n"
                + "Start-Sleep -Seconds 2\n"
                + "for ($i = 0; $i -lt 120; $i++) {\n"
                + "  $jars = @(Get-ChildItem -Path (Join-Path " + mods + " 'ecos-ui-*.jar') -ErrorAction SilentlyContinue)\n"
                + "  if ($jars.Count -eq 0) { break }\n"
                + "  foreach ($jar in $jars) {\n"
                + "    Move-Item -LiteralPath $jar.FullName -Destination "
                + "(Join-Path " + backupDir + " ($jar.Name + '.bak_update')) -Force -ErrorAction SilentlyContinue\n"
                + "  }\n"
                + "  Start-Sleep -Seconds 1\n"
                + "}\n"
                + "for ($i = 0; $i -lt 120; $i++) {\n"
                + "  try { Move-Item -LiteralPath " + p + " -Destination " + t
                + " -Force -ErrorAction Stop; break } catch { Start-Sleep -Seconds 1 }\n"
                + "}\n";
    }

    private static String unixScript(Path backup, Path pending, Path target, long pid) {
        String mods = sh(MODS.toString());
        String b = sh(backup.toString());
        String p = sh(pending.toString());
        String t = sh(target.toString());
        return "#!/bin/sh\n"
                + "while kill -0 " + pid + " 2>/dev/null; do sleep 1; done\n"
                + "sleep 2\n"
                + "i=0\n"
                + "while [ \"$i\" -lt 120 ]; do\n"
                + "  found=0\n"
                + "  for f in " + mods + "/ecos-ui-*.jar; do\n"
                + "    if [ -e \"$f\" ]; then found=1; mv -f \"$f\" " + b + "/\"$(basename \"$f\")\".bak_update 2>/dev/null; fi\n"
                + "  done\n"
                + "  if [ \"$found\" -eq 0 ]; then break; fi\n"
                + "  i=$((i+1)); sleep 1\n"
                + "done\n"
                + "i=0\n"
                + "while [ \"$i\" -lt 120 ]; do\n"
                + "  if mv -f " + p + " " + t + " 2>/dev/null; then break; fi\n"
                + "  i=$((i+1)); sleep 1\n"
                + "done\n";
    }

    /** PowerShell 单引号字符串：内部单引号双写。 */
    private static String ps(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** POSIX 单引号字符串：内部单引号写成 '\''。 */
    private static String sh(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
