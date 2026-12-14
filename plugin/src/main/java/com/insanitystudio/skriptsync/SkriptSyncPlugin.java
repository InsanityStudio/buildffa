package com.insanitystudio.skriptsync;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SkriptSyncPlugin extends JavaPlugin implements CommandExecutor, TabCompleter {

    private static final String RAW_BASE_URL = "https://raw.githubusercontent.com";

    private HttpClient httpClient;
    private final AtomicBoolean syncing = new AtomicBoolean(false);

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        PluginCommand command = getCommand("syncffa");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        } else {
            getLogger().severe("Command 'syncffa' is missing from plugin.yml!");
        }
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("skriptsync.use")) {
            sender.sendMessage(Component.text("You do not have permission to use this command.", NamedTextColor.RED));
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            sender.sendMessage(Component.text("[SkriptSync] Configuration reloaded.", NamedTextColor.GREEN));
            return true;
        }

        if (args.length > 0) {
            sender.sendMessage(Component.text("Usage: /" + label + " [reload]", NamedTextColor.RED));
            return true;
        }

        if (!syncing.compareAndSet(false, true)) {
            sender.sendMessage(Component.text("[SkriptSync] A sync is already in progress.", NamedTextColor.YELLOW));
            return true;
        }

        String repo = getConfig().getString("repo", "").trim();
        String branch = getConfig().getString("branch", "main").trim();
        List<SyncEntry> entries = loadSyncEntries();
        List<String> postSyncCommands = new ArrayList<>(getConfig().getStringList("post-sync-commands"));

        if (repo.isEmpty() || branch.isEmpty()) {
            syncing.set(false);
            sender.sendMessage(Component.text("[SkriptSync] 'repo' and 'branch' must be configured in config.yml.", NamedTextColor.RED));
            return true;
        }

        if (entries.isEmpty()) {
            syncing.set(false);
            sender.sendMessage(Component.text("[SkriptSync] No files configured to sync in config.yml.", NamedTextColor.YELLOW));
            return true;
        }

        Path serverRoot = resolveServerRoot();
        sender.sendMessage(Component.text(
                "[SkriptSync] Syncing " + entries.size() + " file(s) from " + repo + "@" + branch + "...",
                NamedTextColor.AQUA
        ));

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            List<String> errors = new ArrayList<>();
            int syncedCount = 0;

            try {
                for (SyncEntry entry : entries) {
                    try {
                        downloadAndWrite(repo, branch, entry, serverRoot);
                        syncedCount++;
                    } catch (Exception ex) {
                        String message = entry.remote() + " -> " + entry.local() + ": " + ex.getMessage();
                        errors.add(message);
                        getLogger().warning("Failed to sync " + message);
                    }
                }
            } finally {
                int finalSyncedCount = syncedCount;
                Bukkit.getScheduler().runTask(this, () -> {
                    try {
                        if (!errors.isEmpty()) {
                            sender.sendMessage(Component.text(
                                    "[SkriptSync] Completed with errors (" + finalSyncedCount + "/" + entries.size() + " synced):",
                                    NamedTextColor.RED
                            ));
                            for (String error : errors) {
                                sender.sendMessage(Component.text(" - " + error, NamedTextColor.RED));
                            }
                        } else {
                            sender.sendMessage(Component.text(
                                    "[SkriptSync] Successfully synced " + finalSyncedCount + " file(s).",
                                    NamedTextColor.GREEN
                            ));
                        }

                        if (finalSyncedCount > 0 && !postSyncCommands.isEmpty()) {
                            for (String rawCmd : postSyncCommands) {
                                String cmd = rawCmd == null ? "" : rawCmd.trim();
                                if (cmd.isEmpty()) {
                                    continue;
                                }
                                if (cmd.startsWith("/")) {
                                    cmd = cmd.substring(1);
                                }
                                getLogger().info("Running post-sync command: " + cmd);
                                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                            }
                            sender.sendMessage(Component.text(
                                    "[SkriptSync] Executed " + postSyncCommands.size() + " post-sync command(s).",
                                    NamedTextColor.GREEN
                            ));
                        }
                    } finally {
                        syncing.set(false);
                    }
                });
            }
        });

        return true;
    }

    private void downloadAndWrite(String repo, String branch, SyncEntry entry, Path serverRoot)
            throws IOException, InterruptedException {
        String remotePath = entry.remote().startsWith("/") ? entry.remote().substring(1) : entry.remote();
        String url = RAW_BASE_URL + "/" + repo + "/" + branch + "/" + remotePath + "?t=" + System.currentTimeMillis();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Cache-Control", "no-cache, no-store, must-revalidate")
                .header("Pragma", "no-cache")
                .header("User-Agent", "SkriptSync/" + getPluginMeta().getVersion())
                .GET()
                .build();

        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            throw new IOException("HTTP " + status + " from " + url);
        }

        Path targetPath = serverRoot.resolve(entry.local()).normalize();
        if (!targetPath.startsWith(serverRoot)) {
            throw new IOException("Refusing to write outside server directory: " + entry.local());
        }

        Path parent = targetPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Files.write(targetPath, response.body());
        getLogger().info("Synced " + entry.remote() + " -> " + serverRoot.relativize(targetPath));
    }

    private List<SyncEntry> loadSyncEntries() {
        List<Map<?, ?>> rawList = getConfig().getMapList("files");
        List<SyncEntry> entries = new ArrayList<>();
        for (Map<?, ?> map : rawList) {
            Object remoteObj = map.get("remote");
            Object localObj = map.get("local");
            if (remoteObj == null || localObj == null) {
                continue;
            }
            String remote = remoteObj.toString().trim();
            String local = localObj.toString().trim();
            if (!remote.isEmpty() && !local.isEmpty()) {
                entries.add(new SyncEntry(remote, local));
            }
        }
        return entries;
    }

    private Path resolveServerRoot() {
        Path pluginsDir = getDataFolder().toPath().toAbsolutePath().normalize().getParent();
        if (pluginsDir != null && pluginsDir.getParent() != null) {
            return pluginsDir.getParent().normalize();
        }
        return Path.of("").toAbsolutePath().normalize();
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission("skriptsync.use")) {
            return Collections.emptyList();
        }
        if (args.length == 1 && "reload".startsWith(args[0].toLowerCase())) {
            return List.of("reload");
        }
        return Collections.emptyList();
    }

    private record SyncEntry(String remote, String local) {
    }
}
