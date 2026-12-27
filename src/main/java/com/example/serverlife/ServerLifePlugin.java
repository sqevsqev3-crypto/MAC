package com.example.serverlife;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.type.Snow;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

public final class ServerLifePlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final int[] TITLE_GUI_SLOTS = {
            10, 11, 12, 13, 14, 15,
            19, 20, 21, 22, 23, 24
    };
    private static final String[] HUD_KEYS = {
            "\u00A70", "\u00A71", "\u00A72", "\u00A73", "\u00A74",
            "\u00A75", "\u00A76", "\u00A77", "\u00A78", "\u00A79"
    };

    private NamespacedKey graveTagKey;
    private NamespacedKey seasonPdcKey;
    private NamespacedKey weatherPdcKey;

    // 설정값
    private int lanternLightLevel = 11;
    private int teleportWarmupSec = 5;
    private int teleportCooldownSec = 60;
    private int tpaExpireSec = 60;
    private String seasonWorldName = "world";
    private int daysPerSeason = 6;
    private boolean enableSnowPiling = true;
    private int maxSnowLayers = 4;
    private int snowPileRadius = 48;
    private int snowBlocksPerSecond = 80;
    private boolean graveEnabled = true;
    private final Set<String> excludedWorlds = new HashSet<>();

    // 계절 및 스폰 상태
    private Season currentSeason = Season.SPRING;
    private int dayInSeason = 1;
    private WeatherType todayWeather = WeatherType.CLEAR;
    private WeatherType tomorrowWeather = WeatherType.CLEAR;
    private long lastWorldDay = -1L;
    private Location spawnLocation;

    // 런타임 상태
    private final Map<UUID, PlayerProfile> profiles = new HashMap<>();
    private final Map<UUID, Location> activeLanterns = new HashMap<>();
    private final Map<UUID, Scoreboard> playerBoards = new HashMap<>();
    private final Map<UUID, Long> tpCooldownUntil = new HashMap<>();
    private final Map<UUID, WarmupSession> activeWarmups = new HashMap<>();
    private final Map<UUID, TpaRequest> pendingTpa = new HashMap<>();
    private final Map<String, GraveData> gravesById = new HashMap<>();
    private final Map<String, GraveData> gravesByCoord = new HashMap<>();

    private File dataFile;
    private FileConfiguration dataConfig;
    private boolean dataDirty = false;
    private long tickCounter = 0L;
    private int secondCounter = 0;

    private BukkitTask fastTask;
    private BukkitTask secondTask;
    private BukkitTask saveTask;

    // =========================================================================
    // 생명주기
    // =========================================================================

    @Override
    public void onEnable() {
        graveTagKey = new NamespacedKey(this, "grave_id");
        seasonPdcKey = new NamespacedKey(this, "current_season");
        weatherPdcKey = new NamespacedKey(this, "current_weather");
        saveDefaultConfig();
        loadSettings();
        loadDataFile();

        World initWorld = getSeasonWorld();
        if (initWorld != null) {
            syncSeasonToWorldPdc(initWorld);
        }

        getServer().getPluginManager().registerEvents(this, this);
        String[] cmds = {
                "메뉴", "랜턴", "닉네임", "칭호", "칭호관리", "정보",
                "스폰", "스폰설정", "홈", "홈설정",
                "tpa", "수락", "거절", "계절관리"
        };
        for (String c : cmds) {
            var cmd = getCommand(c);
            if (cmd != null) {
                cmd.setExecutor(this);
                cmd.setTabCompleter(this);
            }
        }

        fastTask = Bukkit.getScheduler().runTaskTimer(this, this::runFastTick, 5L, 5L);
        secondTask = Bukkit.getScheduler().runTaskTimer(this, this::runSecondTick, 20L, 20L);
        saveTask = Bukkit.getScheduler().runTaskTimer(this, this::saveIfDirty, 1200L, 1200L);

        for (Player p : Bukkit.getOnlinePlayers()) {
            applyDisplayIdentity(p);
            setupPlayerHud(p);
        }

        getLogger().info("ServerLife v1.1.0 (Paper 26.3) 활성화 완료! 현재 계절: "
                + currentSeason.label + " " + dayInSeason + "일차 (" + todayWeather.label + ")");
    }

    @Override
    public void onDisable() {
        if (fastTask != null) fastTask.cancel();
        if (secondTask != null) secondTask.cancel();
        if (saveTask != null) saveTask.cancel();

        for (Player p : Bukkit.getOnlinePlayers()) {
            clearLantern(p);
        }
        activeWarmups.clear();
        pendingTpa.clear();
        playerBoards.clear();
        saveDataNow();
    }

    // =========================================================================
    // 설정 & 데이터 저장/로드
    // =========================================================================

    private void loadSettings() {
        FileConfiguration cfg = getConfig();
        lanternLightLevel = Math.max(1, Math.min(15, cfg.getInt("lantern.light-level", 11)));
        teleportWarmupSec = Math.max(1, cfg.getInt("teleport.warmup-seconds", 5));
        teleportCooldownSec = Math.max(0, cfg.getInt("teleport.cooldown-seconds", 60));
        tpaExpireSec = Math.max(10, cfg.getInt("teleport.tpa-expire-seconds", 60));
        seasonWorldName = cfg.getString("season.world-name", "world");
        daysPerSeason = Math.max(1, cfg.getInt("season.days-per-season", 6));
        enableSnowPiling = cfg.getBoolean("season.enable-snow-piling", true);
        maxSnowLayers = Math.max(1, Math.min(8, cfg.getInt("season.max-snow-layers", 4)));
        snowPileRadius = Math.max(16, Math.min(96, cfg.getInt("season.snow-pile-radius", 48)));
        snowBlocksPerSecond = Math.max(12, Math.min(200, cfg.getInt("season.snow-blocks-per-second", 80)));
        graveEnabled = cfg.getBoolean("grave.enabled", true);
        excludedWorlds.clear();
        for (String wName : cfg.getStringList("excluded-worlds")) {
            if (wName != null && !wName.isBlank()) {
                excludedWorlds.add(wName.toLowerCase(Locale.ROOT));
            }
        }
        if (excludedWorlds.isEmpty()) {
            excludedWorlds.add("dungeon_world");
        }
    }

    private boolean isExcludedWorld(World world) {
        return world != null && excludedWorlds.contains(world.getName().toLowerCase(Locale.ROOT));
    }

    private void syncSeasonToWorldPdc(World world) {
        if (world == null) return;
        world.getPersistentDataContainer().set(seasonPdcKey, PersistentDataType.STRING, currentSeason.name());
        world.getPersistentDataContainer().set(weatherPdcKey, PersistentDataType.STRING, todayWeather.name());
    }

    private void loadDataFile() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) {
            try {
                File parent = dataFile.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                dataFile.createNewFile();
            } catch (IOException e) {
                getLogger().log(Level.SEVERE, "data.yml 생성 실패", e);
            }
        }
        dataConfig = YamlConfiguration.loadConfiguration(dataFile);

        // 계절
        currentSeason = Season.fromName(dataConfig.getString("season.current", "SPRING"));
        dayInSeason = Math.max(1, Math.min(daysPerSeason, dataConfig.getInt("season.day", 1)));
        todayWeather = WeatherType.fromName(dataConfig.getString("season.today", "CLEAR"));
        tomorrowWeather = WeatherType.fromName(dataConfig.getString("season.tomorrow", rollWeatherFor(currentSeason).name()));
        lastWorldDay = dataConfig.getLong("season.last-world-day", -1L);
        spawnLocation = deserializeLoc(dataConfig.getConfigurationSection("spawn"));

        // 플레이어 프로필
        profiles.clear();
        ConfigurationSection pSec = dataConfig.getConfigurationSection("players");
        if (pSec != null) {
            for (String key : pSec.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(key);
                    ConfigurationSection s = pSec.getConfigurationSection(key);
                    if (s == null) continue;
                    PlayerProfile prof = new PlayerProfile();
                    prof.nickname = s.getString("nickname", null);
                    prof.equippedTitle = TitleDef.fromName(s.getString("equipped-title", null));
                    prof.unlockedTitles.addAll(s.getStringList("unlocked-titles"));
                    prof.lanternEnabled = s.getBoolean("lantern", false);
                    prof.hudEnabled = s.getBoolean("hud", true);
                    prof.mined = s.getInt("stats.mined", 0);
                    prof.harvested = s.getInt("stats.harvested", 0);
                    prof.chopped = s.getInt("stats.chopped", 0);
                    prof.fished = s.getInt("stats.fished", 0);
                    prof.eaten = s.getInt("stats.eaten", 0);
                    prof.killed = s.getInt("stats.killed", 0);
                    prof.playMinutes = s.getInt("stats.play-minutes", 0);
                    prof.homeLocation = deserializeLoc(s.getConfigurationSection("home"));
                    profiles.put(uuid, prof);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        // 무덤 데이터
        gravesById.clear();
        gravesByCoord.clear();
        ConfigurationSection gSec = dataConfig.getConfigurationSection("graves");
        if (gSec != null) {
            for (String id : gSec.getKeys(false)) {
                ConfigurationSection s = gSec.getConfigurationSection(id);
                if (s == null) continue;
                try {
                    UUID owner = UUID.fromString(s.getString("owner", ""));
                    String ownerName = s.getString("owner-name", "알 수 없음");
                    String wName = s.getString("world", "world");
                    int x = s.getInt("x");
                    int y = s.getInt("y");
                    int z = s.getInt("z");
                    List<ItemStack> items = new ArrayList<>();
                    List<?> raw = s.getList("items");
                    if (raw != null) {
                        for (Object o : raw) {
                            if (o instanceof ItemStack stack && !stack.getType().isAir()) {
                                items.add(stack);
                            }
                        }
                    }
                    GraveData gd = new GraveData(id, owner, ownerName, wName, x, y, z, items);
                    gravesById.put(id, gd);
                    gravesByCoord.put(coordKey(wName, x, y, z), gd);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private void saveIfDirty() {
        if (dataDirty) saveDataNow();
    }

    private void saveDataNow() {
        if (dataConfig == null || dataFile == null) return;

        dataConfig.set("season.current", currentSeason.name());
        dataConfig.set("season.day", dayInSeason);
        dataConfig.set("season.today", todayWeather.name());
        dataConfig.set("season.tomorrow", tomorrowWeather.name());
        dataConfig.set("season.last-world-day", lastWorldDay);
        serializeLoc(dataConfig, "spawn", spawnLocation);

        dataConfig.set("players", null);
        for (var entry : profiles.entrySet()) {
            String base = "players." + entry.getKey();
            PlayerProfile p = entry.getValue();
            dataConfig.set(base + ".nickname", p.nickname);
            dataConfig.set(base + ".equipped-title", p.equippedTitle != null ? p.equippedTitle.name() : null);
            dataConfig.set(base + ".unlocked-titles", new ArrayList<>(p.unlockedTitles));
            dataConfig.set(base + ".lantern", p.lanternEnabled);
            dataConfig.set(base + ".hud", p.hudEnabled);
            dataConfig.set(base + ".stats.mined", p.mined);
            dataConfig.set(base + ".stats.harvested", p.harvested);
            dataConfig.set(base + ".stats.chopped", p.chopped);
            dataConfig.set(base + ".stats.fished", p.fished);
            dataConfig.set(base + ".stats.eaten", p.eaten);
            dataConfig.set(base + ".stats.killed", p.killed);
            dataConfig.set(base + ".stats.play-minutes", p.playMinutes);
            serializeLoc(dataConfig, base + ".home", p.homeLocation);
        }

        dataConfig.set("graves", null);
        for (var entry : gravesById.entrySet()) {
            String base = "graves." + entry.getKey();
            GraveData g = entry.getValue();
            dataConfig.set(base + ".owner", g.owner.toString());
            dataConfig.set(base + ".owner-name", g.ownerName);
            dataConfig.set(base + ".world", g.worldName);
            dataConfig.set(base + ".x", g.x);
            dataConfig.set(base + ".y", g.y);
            dataConfig.set(base + ".z", g.z);
            dataConfig.set(base + ".items", g.items);
        }

        try {
            dataConfig.save(dataFile);
            dataDirty = false;
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "data.yml 저장 실패", e);
        }
    }

    private PlayerProfile getProfile(UUID uuid) {
        return profiles.computeIfAbsent(uuid, ignored -> new PlayerProfile());
    }

    private void serializeLoc(FileConfiguration cfg, String path, Location loc) {
        if (loc == null || loc.getWorld() == null) {
            cfg.set(path, null);
            return;
        }
        cfg.set(path + ".world", loc.getWorld().getName());
        cfg.set(path + ".x", loc.getX());
        cfg.set(path + ".y", loc.getY());
        cfg.set(path + ".z", loc.getZ());
        cfg.set(path + ".yaw", (double) loc.getYaw());
        cfg.set(path + ".pitch", (double) loc.getPitch());
    }

    private Location deserializeLoc(ConfigurationSection sec) {
        if (sec == null) return null;
        World w = Bukkit.getWorld(sec.getString("world", ""));
        if (w == null) return null;
        return new Location(
                w,
                sec.getDouble("x"),
                sec.getDouble("y"),
                sec.getDouble("z"),
                (float) sec.getDouble("yaw"),
                (float) sec.getDouble("pitch")
        );
    }

    // =========================================================================
    // 주기 루프: 0.25초 (랜턴 · 칭호 오라 · 사계절 파티클) & 1초 (계절 · 눈 · HUD · 텔레포트)
    // =========================================================================

    private void runFastTick() {
        tickCounter++;
        World seasonWorld = getSeasonWorld();

        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerProfile prof = getProfile(player.getUniqueId());

            // 1. 자동 랜턴 갱신
            updatePlayerLantern(player, prof);

            // 2. 칭호 오라 파티클 (0.5초마다 은은하게)
            if (tickCounter % 2 == 0 && prof.equippedTitle != null) {
                spawnTitleAura(player, prof.equippedTitle);
            }

            // 3. 사계절 환경 파티클 (야외일 때만)
            if (seasonWorld != null && player.getWorld().equals(seasonWorld)) {
                spawnSeasonAmbient(player);
            }
        }
    }

    private void runSecondTick() {
        secondCounter++;
        long now = System.currentTimeMillis();

        // 1. 계절/날짜 진행 체크 & 눈 쌓임/녹음 처리
        World seasonWorld = getSeasonWorld();
        if (seasonWorld != null) {
            checkSeasonDayTransition(seasonWorld);
            processSnowDynamics(seasonWorld);
        }

        // 2. 1분마다 플레이 시간 칭호 체크
        boolean minuteTick = (secondCounter % 60 == 0);

        // 3. 텔레포트 워밍업 카운트다운
        processWarmups(now);

        // 4. 만료된 TPA 정리
        pendingTpa.entrySet().removeIf(e -> now >= e.getValue().expiresAt);

        // 5. 플레이어 HUD 갱신 & 플레이 시간 증가
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerProfile prof = getProfile(p.getUniqueId());
            if (minuteTick) {
                prof.playMinutes += 1;
                dataDirty = true;
                checkTitleUnlocks(p, prof);
            }
            if (prof.hudEnabled) {
                updatePlayerHud(p, prof);
            }
        }
    }

    // =========================================================================
    // 1. 자동 랜턴 (클라이언트 가상 LIGHT 블록)
    // =========================================================================

    private void updatePlayerLantern(Player player, PlayerProfile prof) {
        if (!prof.lanternEnabled
                || player.hasPotionEffect(PotionEffectType.NIGHT_VISION)
                || player.isInWater()
                || player.isInLava()) {
            clearLantern(player);
            return;
        }

        Location target = findLightAirLocation(player);
        Location prev = activeLanterns.get(player.getUniqueId());

        if (target == null) {
            clearLantern(player);
            return;
        }
        if (prev != null && prev.getWorld() != null && prev.getWorld().equals(target.getWorld())
                && prev.getBlockX() == target.getBlockX()
                && prev.getBlockY() == target.getBlockY()
                && prev.getBlockZ() == target.getBlockZ()) {
            return;
        }

        clearLantern(player);
        BlockData lightData = Material.LIGHT.createBlockData();
        if (lightData instanceof Levelled lv) {
            lv.setLevel(lanternLightLevel);
        }
        player.sendBlockChange(target, lightData);
        activeLanterns.put(player.getUniqueId(), target);
    }

    private Location findLightAirLocation(Player player) {
        Block eyeBlock = player.getEyeLocation().getBlock();
        if (isAirOnly(eyeBlock.getType())) return eyeBlock.getLocation();
        Block feetBlock = player.getLocation().getBlock();
        if (isAirOnly(feetBlock.getType())) return feetBlock.getLocation();
        return null;
    }

    private boolean isAirOnly(Material m) {
        return m == Material.AIR || m == Material.CAVE_AIR;
    }

    private void clearLantern(Player player) {
        Location prev = activeLanterns.remove(player.getUniqueId());
        if (prev != null && prev.getWorld() != null && prev.getWorld().equals(player.getWorld())) {
            if (prev.getWorld().isChunkLoaded(prev.getBlockX() >> 4, prev.getBlockZ() >> 4)) {
                player.sendBlockChange(prev, prev.getBlock().getBlockData());
            }
        }
    }

    // =========================================================================
    // 2. 한글 닉네임 · 칭호 · 오라 파티클 · 채팅/Tab 연동
    // =========================================================================

    private String getDisplayNick(Player player) {
        PlayerProfile prof = getProfile(player.getUniqueId());
        return (prof.nickname != null && !prof.nickname.isBlank()) ? prof.nickname : player.getName();
    }

    private Component buildNameComponent(Player player) {
        PlayerProfile prof = getProfile(player.getUniqueId());
        String nick = getDisplayNick(player);
        if (prof.equippedTitle != null) {
            return Component.text("[" + prof.equippedTitle.titleName + "] ", prof.equippedTitle.color, TextDecoration.BOLD)
                    .append(Component.text(nick, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
        }
        return Component.text(nick, NamedTextColor.WHITE);
    }

    private void applyDisplayIdentity(Player player) {
        Component comp = buildNameComponent(player);
        player.displayName(comp);
        player.playerListName(comp);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        Player source = event.getPlayer();
        Component nameComp = buildNameComponent(source);
        event.renderer((src, displayName, message, viewer) ->
                nameComp.append(Component.text(": ", NamedTextColor.GRAY))
                        .append(message.colorIfAbsent(NamedTextColor.WHITE))
        );
    }

    private void spawnTitleAura(Player player, TitleDef title) {
        Location base = player.getLocation().add(0, 1.0, 0);
        double angle = (tickCounter * 0.45) % (Math.PI * 2);
        double ox = Math.cos(angle) * 0.65;
        double oz = Math.sin(angle) * 0.65;
        Location pLoc = base.clone().add(ox, 0.25 * Math.sin(angle * 2), oz);
        World w = player.getWorld();

        switch (title) {
            case PASSIONATE_MINER -> w.spawnParticle(Particle.FLAME, pLoc, 2, 0.1, 0.1, 0.1, 0.01);
            case DEEPSLATE_EXPLORER -> w.spawnParticle(Particle.SOUL_FIRE_FLAME, pLoc, 2, 0.1, 0.1, 0.1, 0.01);
            case HONEST_FARMER -> w.spawnParticle(Particle.COMPOSTER, pLoc, 3, 0.2, 0.2, 0.2, 0.01);
            case HEALING_FARMER -> w.spawnParticle(Particle.HAPPY_VILLAGER, pLoc, 2, 0.2, 0.2, 0.2, 0.01);
            case FOREST_KEEPER -> w.spawnParticle(Particle.SPORE_BLOSSOM_AIR, pLoc, 3, 0.25, 0.25, 0.25, 0.01);
            case LUMBER_MASTER -> w.spawnParticle(Particle.CHERRY_LEAVES, pLoc, 2, 0.25, 0.2, 0.25, 0.01);
            case MASTER_ANGLER -> w.spawnParticle(Particle.GLOW, pLoc, 3, 0.2, 0.2, 0.2, 0.01);
            case LEVIATHAN_LORD -> w.spawnParticle(Particle.END_ROD, pLoc, 2, 0.15, 0.2, 0.15, 0.01);
            case GOURMET -> w.spawnParticle(Particle.HEART, base.clone().add(ox, 0.6, oz), 1, 0.1, 0.1, 0.1, 0.01);
            case UNYIELDING -> w.spawnParticle(Particle.ELECTRIC_SPARK, pLoc, 2, 0.15, 0.2, 0.15, 0.01);
            case MONSTER_HUNTER -> w.spawnParticle(Particle.CRIT, pLoc, 2, 0.15, 0.15, 0.15, 0.02);
            case SLAYER -> {
                w.spawnParticle(Particle.DUST, pLoc, 2, 0.15, 0.2, 0.15, 0.0,
                        new Particle.DustOptions(Color.fromRGB(190, 20, 30), 1.1f));
                w.spawnParticle(Particle.SMOKE, pLoc, 1, 0.1, 0.1, 0.1, 0.01);
            }
        }
    }

    private void openTitleGui(Player player) {
        TitleGuiHolder holder = new TitleGuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 36, plainBold("명예 칭호 & 오라 선택", NamedTextColor.GOLD));
        holder.setInventory(inv);
        renderTitleGui(inv, player);
        player.openInventory(inv);
    }

    private void renderTitleGui(Inventory inv, Player player) {
        inv.clear();
        ItemStack bg = makeIcon(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, bg);

        PlayerProfile prof = getProfile(player.getUniqueId());
        TitleDef[] all = TitleDef.values();
        for (int i = 0; i < all.length && i < TITLE_GUI_SLOTS.length; i++) {
            TitleDef def = all[i];
            boolean unlocked = prof.unlockedTitles.contains(def.name());
            boolean equipped = prof.equippedTitle == def;
            int progress = getStatValue(prof, def.statType);

            List<Component> lore = new ArrayList<>();
            lore.add(plain("오라 효과: ", NamedTextColor.GRAY).append(plainBold(def.auraName, def.color)));
            lore.add(plain("해금 조건: " + def.condText, NamedTextColor.WHITE));
            lore.add(plain("진행도: " + progress + " / " + def.targetCount, unlocked ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
            lore.add(Component.empty());
            if (equipped) {
                lore.add(plainBold("★ 현재 장착 중 (클릭 시 해제)", NamedTextColor.GOLD));
            } else if (unlocked) {
                lore.add(plain("▶ 클릭하여 칭호 & 오라 장착", NamedTextColor.GREEN));
            } else {
                lore.add(plain("✖ 아직 잠겨 있습니다", NamedTextColor.RED));
            }

            Material mat = unlocked ? def.icon : Material.GRAY_DYE;
            ItemStack icon = makeIcon(mat, plainBold("[" + def.titleName + "]", unlocked ? def.color : NamedTextColor.DARK_GRAY), lore);
            if (equipped) {
                ItemMeta m = icon.getItemMeta();
                if (m != null) {
                    m.setEnchantmentGlintOverride(true);
                    icon.setItemMeta(m);
                }
            }
            inv.setItem(TITLE_GUI_SLOTS[i], icon);
        }

        inv.setItem(31, makeIcon(Material.BARRIER, plainBold("칭호 해제", NamedTextColor.RED),
                List.of(plain("장착 중인 칭호와 오라를 해제합니다.", NamedTextColor.GRAY))));
    }

    @EventHandler
    public void onGuiDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof TitleGuiHolder || holder instanceof MenuGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (!(holder instanceof TitleGuiHolder || holder instanceof MenuGuiHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClickedInventory() == null
                || !event.getClickedInventory().equals(event.getView().getTopInventory())) return;

        if (holder instanceof MenuGuiHolder) {
            handleMenuGuiClick(player, event.getSlot(), event.isShiftClick());
            return;
        }

        int slot = event.getSlot();
        PlayerProfile prof = getProfile(player.getUniqueId());

        if (slot == 31) {
            prof.equippedTitle = null;
            dataDirty = true;
            applyDisplayIdentity(player);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 0.9f);
            player.sendMessage(plain("[칭호] 칭호와 오라를 해제했습니다.", NamedTextColor.GRAY));
            renderTitleGui(event.getView().getTopInventory(), player);
            return;
        }

        TitleDef[] all = TitleDef.values();
        for (int i = 0; i < all.length && i < TITLE_GUI_SLOTS.length; i++) {
            if (TITLE_GUI_SLOTS[i] != slot) continue;
            TitleDef def = all[i];
            if (!prof.unlockedTitles.contains(def.name())) {
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
                player.sendMessage(errorMsg("아직 해금되지 않은 칭호입니다! (" + getStatValue(prof, def.statType) + "/" + def.targetCount + ")"));
                return;
            }
            if (prof.equippedTitle == def) {
                prof.equippedTitle = null;
                player.sendMessage(plain("[칭호] 칭호를 해제했습니다.", NamedTextColor.GRAY));
            } else {
                prof.equippedTitle = def;
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
                player.sendMessage(Component.text("[칭호 장착] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(plainBold("[" + def.titleName + "] ", def.color))
                        .append(plain("오라(" + def.auraName + ")가 활성화되었습니다!", NamedTextColor.GREEN)));
            }
            dataDirty = true;
            applyDisplayIdentity(player);
            renderTitleGui(event.getView().getTopInventory(), player);
            return;
        }
    }

    private int getStatValue(PlayerProfile prof, StatType type) {
        return switch (type) {
            case MINE -> prof.mined;
            case HARVEST -> prof.harvested;
            case CHOP -> prof.chopped;
            case FISH -> prof.fished;
            case EAT -> prof.eaten;
            case PLAY_MIN -> prof.playMinutes;
            case KILL -> prof.killed;
        };
    }

    private void checkTitleUnlocks(Player player, PlayerProfile prof) {
        for (TitleDef def : TitleDef.values()) {
            if (prof.unlockedTitles.contains(def.name())) continue;
            if (getStatValue(prof, def.statType) >= def.targetCount) {
                prof.unlockedTitles.add(def.name());
                dataDirty = true;
                player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.15f);
                player.sendMessage(Component.text("[칭호 해금!] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(plainBold("[" + def.titleName + "] ", def.color))
                        .append(plain("칭호를 획득했습니다! (/칭호 로 장착)", NamedTextColor.YELLOW)));
            }
        }
    }

    // 칭호 진행도 기록 이벤트
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreakStat(BlockBreakEvent event) {
        Player p = event.getPlayer();
        Block b = event.getBlock();
        Material m = b.getType();
        PlayerProfile prof = getProfile(p.getUniqueId());
        String name = m.name();

        if (name.endsWith("_ORE") || m == Material.STONE || m == Material.DEEPSLATE || m == Material.ANCIENT_DEBRIS) {
            prof.mined++;
            dataDirty = true;
            checkTitleUnlocks(p, prof);
        } else if (name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_STEM")) {
            prof.chopped++;
            dataDirty = true;
            checkTitleUnlocks(p, prof);
        } else if (b.getBlockData() instanceof Ageable age && age.getAge() >= age.getMaximumAge()) {
            prof.harvested++;
            dataDirty = true;
            checkTitleUnlocks(p, prof);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFishStat(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = event.getPlayer();
        PlayerProfile prof = getProfile(p.getUniqueId());
        prof.fished++;
        dataDirty = true;
        checkTitleUnlocks(p, prof);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEatStat(PlayerItemConsumeEvent event) {
        if (!event.getItem().getType().isEdible()) return;
        Player p = event.getPlayer();
        PlayerProfile prof = getProfile(p.getUniqueId());
        prof.eaten++;
        dataDirty = true;
        checkTitleUnlocks(p, prof);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMobKillStat(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Monster)) return;
        Player killer = event.getEntity().getKiller();
        if (killer == null) return;
        PlayerProfile prof = getProfile(killer.getUniqueId());
        prof.killed++;
        dataDirty = true;
        checkTitleUnlocks(killer, prof);
    }

    // =========================================================================
    // 3. 오른쪽 HUD 사이드바 (/정보 ON/OFF)
    // =========================================================================

    private void setupPlayerHud(Player player) {
        PlayerProfile prof = getProfile(player.getUniqueId());
        if (!prof.hudEnabled) {
            player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            playerBoards.remove(player.getUniqueId());
            return;
        }
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective obj = board.registerNewObjective("serverlife_hud", Criteria.DUMMY,
                plainBold("✦ 서버 생활 정보 ✦", NamedTextColor.GOLD));
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);

        for (int i = 0; i < 8; i++) {
            Team team = board.registerNewTeam("hud_" + i);
            team.addEntry(HUD_KEYS[i]);
            obj.getScore(HUD_KEYS[i]).setScore(8 - i);
        }
        playerBoards.put(player.getUniqueId(), board);
        player.setScoreboard(board);
        updatePlayerHud(player, prof);
    }

    private void updatePlayerHud(Player player, PlayerProfile prof) {
        Scoreboard board = playerBoards.get(player.getUniqueId());
        if (board == null) {
            setupPlayerHud(player);
            return;
        }
        Location loc = player.getLocation();
        World w = getSeasonWorld();
        String timeStr = (w != null) ? formatMinecraftTime(w.getTime()) : "06:00";
        String auraText = (prof.equippedTitle != null) ? prof.equippedTitle.auraName : "없음";
        NamedTextColor auraColor = (prof.equippedTitle != null) ? prof.equippedTitle.color : NamedTextColor.DARK_GRAY;

        setHudLine(board, 0, Component.text("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        setHudLine(board, 1, plain("계절: ", NamedTextColor.GRAY)
                .append(plainBold(currentSeason.label + " " + dayInSeason + "일차", currentSeason.color)));
        setHudLine(board, 2, plain("날씨: ", NamedTextColor.GRAY)
                .append(plain(todayWeather.label, NamedTextColor.AQUA)));
        setHudLine(board, 3, plain("시각: ", NamedTextColor.GRAY)
                .append(plain(timeStr, NamedTextColor.YELLOW)));
        setHudLine(board, 4, plain("좌표: ", NamedTextColor.GRAY)
                .append(plain(loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ(), NamedTextColor.WHITE)));
        setHudLine(board, 5, plain("오라: ", NamedTextColor.GRAY)
                .append(plainBold(auraText, auraColor)));
        setHudLine(board, 6, plain("랜턴: ", NamedTextColor.GRAY)
                .append(plain(prof.lanternEnabled ? "켜짐" : "꺼짐", prof.lanternEnabled ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY)));
        setHudLine(board, 7, Component.text("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
    }

    private void setHudLine(Scoreboard board, int idx, Component comp) {
        Team t = board.getTeam("hud_" + idx);
        if (t != null) t.prefix(comp);
    }

    private String formatMinecraftTime(long ticks) {
        long shifted = (ticks + 6000L) % 24000L;
        int hour = (int) (shifted / 1000L);
        int minute = (int) (((shifted % 1000L) * 60L) / 1000L);
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    // =========================================================================
    // 4. 무덤 시스템 (CustomForge HIGH 이후 HIGHEST 실행 -> 일반 아이템만 안전 보관)
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDeathGrave(PlayerDeathEvent event) {
        if (!graveEnabled || event.getKeepInventory()) return;
        List<ItemStack> drops = event.getDrops();
        if (drops.isEmpty()) return;

        Player player = event.getEntity();
        Location base = player.getLocation();
        World world = base.getWorld();
        if (world == null || isExcludedWorld(world)) return;

        Location graveLoc = findSafeGraveLocation(base);
        if (graveLoc == null) return;

        List<ItemStack> stored = new ArrayList<>();
        for (ItemStack item : drops) {
            if (item != null && !item.getType().isAir()) {
                stored.add(item.clone());
            }
        }
        if (stored.isEmpty()) return;
        drops.clear();

        String graveId = UUID.randomUUID().toString();
        String nick = getDisplayNick(player);
        Block block = graveLoc.getBlock();
        block.setType(Material.CHISELED_STONE_BRICKS, false);

        GraveData gd = new GraveData(
                graveId, player.getUniqueId(), nick,
                world.getName(), block.getX(), block.getY(), block.getZ(), stored
        );
        gravesById.put(graveId, gd);
        gravesByCoord.put(coordKey(world.getName(), block.getX(), block.getY(), block.getZ()), gd);
        dataDirty = true;

        Location holoLoc = block.getLocation().add(0.5, 1.35, 0.5);
        Component holoText = plainBold("✝ " + nick + "님의 무덤 ✝", NamedTextColor.GOLD)
                .append(Component.newline())
                .append(plain("우클릭하여 아이템 " + stored.size() + "종 회수", NamedTextColor.YELLOW));
        world.spawn(holoLoc, TextDisplay.class, td -> {
            td.text(holoText);
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setPersistent(true);
            td.setInvulnerable(true);
            td.getPersistentDataContainer().set(graveTagKey, PersistentDataType.STRING, graveId);
        });

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (player.isOnline()) {
                player.sendMessage(Component.text("[무덤 생성] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(plain("일반 아이템이 안전하게 보관되었습니다! 좌표: ", NamedTextColor.WHITE))
                        .append(plainBold(world.getName() + " (" + block.getX() + ", " + block.getY() + ", " + block.getZ() + ")", NamedTextColor.AQUA)));
            }
        }, 3L);
    }

    private Location findSafeGraveLocation(Location origin) {
        World w = origin.getWorld();
        if (w == null) return null;
        int minY = w.getMinHeight() + 1;
        int maxY = w.getMaxHeight() - 2;
        int x = origin.getBlockX();
        int y = Math.max(minY, Math.min(maxY, origin.getBlockY()));
        int z = origin.getBlockZ();

        for (int dy = 0; dy <= 10; dy++) {
            int cy = y + dy;
            if (cy > maxY) break;
            Block b = w.getBlockAt(x, cy, z);
            if ((b.isEmpty() || b.isLiquid() || b.isPassable())
                    && !gravesByCoord.containsKey(coordKey(w.getName(), x, cy, z))) {
                return b.getLocation();
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGraveInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        Block b = event.getClickedBlock();
        if (b == null) return;

        String key = coordKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        GraveData gd = gravesByCoord.get(key);
        if (gd == null) return;

        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!player.getUniqueId().equals(gd.owner) && !player.hasPermission("serverlife.admin")) {
            player.sendMessage(errorMsg(gd.ownerName + "님의 무덤입니다! 본인만 회수할 수 있습니다."));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        gravesByCoord.remove(key);
        gravesById.remove(gd.id);
        dataDirty = true;

        b.setType(Material.AIR, false);
        removeGraveHologram(b.getLocation(), gd.id);

        for (ItemStack item : gd.items) {
            var left = player.getInventory().addItem(item);
            for (ItemStack drop : left.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.75f, 1.25f);
        player.getWorld().spawnParticle(Particle.END_ROD, b.getLocation().add(0.5, 0.6, 0.5), 18, 0.4, 0.4, 0.4, 0.05);
        player.sendMessage(Component.text("[무덤 회수] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                .append(plain("보관된 아이템을 모두 회수했습니다!", NamedTextColor.WHITE)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGraveBreakProtect(BlockBreakEvent event) {
        Block b = event.getBlock();
        if (gravesByCoord.containsKey(coordKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()))) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(errorMsg("무덤은 부술 수 없습니다. 우클릭으로 회수해 주세요!"));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplodeGrave(EntityExplodeEvent event) {
        event.blockList().removeIf(b -> gravesByCoord.containsKey(coordKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplodeGrave(BlockExplodeEvent event) {
        event.blockList().removeIf(b -> gravesByCoord.containsKey(coordKey(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())));
    }

    private void removeGraveHologram(Location loc, String graveId) {
        World w = loc.getWorld();
        if (w == null) return;
        for (Entity e : w.getNearbyEntities(loc.clone().add(0.5, 1.35, 0.5), 2.5, 2.5, 2.5)) {
            if (e instanceof TextDisplay td) {
                String tag = td.getPersistentDataContainer().get(graveTagKey, PersistentDataType.STRING);
                if (graveId.equals(tag)) td.remove();
            }
        }
    }

    private String coordKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    // =========================================================================
    // 5. 텔레포트 (5초 딜레이 · 움직임/피격 취소 · 1분 쿨타임)
    // =========================================================================

    private void startTeleportWarmup(Player player, Location fixedDest, UUID targetPlayerId, String label) {
        if (isExcludedWorld(player.getWorld()) || (fixedDest != null && isExcludedWorld(fixedDest.getWorld()))) {
            player.sendMessage(errorMsg("던전 등 특수 월드에서는 텔레포트를 사용할 수 없습니다!"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        if (!player.hasPermission("serverlife.admin")) {
            long cdEnd = tpCooldownUntil.getOrDefault(uuid, 0L);
            if (now < cdEnd) {
                long rem = Math.max(1L, (cdEnd - now + 999L) / 1000L);
                player.sendMessage(errorMsg("텔레포트 재사용 대기 중입니다! (" + rem + "초 남음)"));
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
                return;
            }
        }

        activeWarmups.put(uuid, new WarmupSession(
                player.getLocation().clone(), fixedDest, targetPlayerId, label, teleportWarmupSec
        ));
        player.sendMessage(Component.text("[이동 준비] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(plain(teleportWarmupSec + "초 후 " + label + "(으)로 이동합니다. 움직이지 마세요!", NamedTextColor.YELLOW)));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.2f);
    }

    private void processWarmups(long now) {
        var it = activeWarmups.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            UUID uuid = entry.getKey();
            WarmupSession ws = entry.getValue();
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                it.remove();
                continue;
            }

            if (ws.secondsLeft > 0) {
                player.sendActionBar(plainBold("[이동 중] " + ws.secondsLeft + "초 후 " + ws.label + " 도착...", NamedTextColor.AQUA));
                player.getWorld().spawnParticle(Particle.PORTAL, player.getLocation().add(0, 1.0, 0), 14, 0.4, 0.6, 0.4, 0.08);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.2f);
                ws.secondsLeft -= 1;
                continue;
            }

            it.remove();
            Location dest = ws.fixedDest;
            if (ws.targetPlayerId != null) {
                Player target = Bukkit.getPlayer(ws.targetPlayerId);
                if (target == null || !target.isOnline()) {
                    player.sendMessage(errorMsg("상대방이 오프라인 상태여서 이동이 취소되었습니다."));
                    continue;
                }
                dest = target.getLocation();
            }
            if (dest == null || dest.getWorld() == null) {
                player.sendMessage(errorMsg("이동 목적지를 찾을 수 없습니다."));
                continue;
            }

            clearLantern(player);
            player.teleport(dest);
            tpCooldownUntil.put(uuid, now + teleportCooldownSec * 1000L);
            player.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.1f);
            dest.getWorld().spawnParticle(Particle.END_ROD, dest.clone().add(0, 1.0, 0), 20, 0.4, 0.6, 0.4, 0.06);
            player.sendMessage(Component.text("[이동 완료] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                    .append(plain(ws.label + "(으)로 이동했습니다!", NamedTextColor.WHITE)));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMoveCancelWarmup(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        WarmupSession ws = activeWarmups.get(uuid);
        if (ws == null) return;
        Location to = event.getTo();
        if (to.getWorld() != null && to.getWorld().equals(ws.startLoc.getWorld())
                && to.distanceSquared(ws.startLoc) > 0.16) {
            activeWarmups.remove(uuid);
            event.getPlayer().sendMessage(errorMsg("움직여서 텔레포트가 취소되었습니다!"));
            event.getPlayer().playSound(event.getPlayer().getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 0.9f);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamageCancelWarmup(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (activeWarmups.remove(player.getUniqueId()) != null) {
            player.sendMessage(errorMsg("피해를 입어 텔레포트가 취소되었습니다!"));
        }
    }

    // =========================================================================
    // 6. 6일 주기 사계절 · 기상청 뉴스 · 파티클 연출 · 겨울 눈 쌓임/봄 녹음
    // =========================================================================

    private World getSeasonWorld() {
        World w = Bukkit.getWorld(seasonWorldName);
        if (w != null) return w;
        for (World cand : Bukkit.getWorlds()) {
            if (cand.getEnvironment() == World.Environment.NORMAL) return cand;
        }
        return null;
    }

    private void checkSeasonDayTransition(World world) {
        long currentDay = world.getFullTime() / 24000L;
        if (lastWorldDay == -1L) {
            lastWorldDay = currentDay;
            applyWeatherToWorld(world, todayWeather);
            syncSeasonToWorldPdc(world);
            dataDirty = true;
            return;
        }
        if (currentDay != lastWorldDay) {
            lastWorldDay = currentDay;
            advanceSeasonDay(world, true);
        }
    }

    private void advanceSeasonDay(World world, boolean broadcast) {
        dayInSeason++;
        boolean seasonChanged = false;
        if (dayInSeason > daysPerSeason) {
            dayInSeason = 1;
            currentSeason = currentSeason.next();
            seasonChanged = true;
        }

        todayWeather = tomorrowWeather;
        Season nextDaySeason = (dayInSeason == daysPerSeason) ? currentSeason.next() : currentSeason;
        tomorrowWeather = rollWeatherFor(nextDaySeason);
        applyWeatherToWorld(world, todayWeather);
        syncSeasonToWorldPdc(world);
        dataDirty = true;

        if (broadcast) {
            if (seasonChanged) {
                Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", currentSeason.color));
                Bukkit.broadcast(Component.text("[계절 변화] ", currentSeason.color, TextDecoration.BOLD)
                        .append(plain("새로운 계절, ", NamedTextColor.WHITE))
                        .append(plainBold(currentSeason.label, currentSeason.color))
                        .append(plain("이(가) 찾아왔습니다!", NamedTextColor.YELLOW)));
                Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", currentSeason.color));
            }
            broadcastWeatherNews(nextDaySeason);
        }
    }

    private void broadcastWeatherNews(Season tomorrowSeason) {
        String forecastLine = switch (tomorrowSeason) {
            case SPRING -> (tomorrowWeather == WeatherType.RAIN)
                    ? "내일은 촉촉한 봄비가 내릴 예정입니다."
                    : "내일은 화창한 봄바람과 함께 벚꽃이 흩날리겠습니다.";
            case SUMMER -> (tomorrowWeather == WeatherType.STORM)
                    ? "내일은 강한 여름 소나기와 천둥번개가 예상되니 주의하세요!"
                    : (tomorrowWeather == WeatherType.RAIN
                    ? "내일은 시원한 여름 소나기가 지나가겠습니다."
                    : "내일은 쨍쨍하고 무더운 여름 날씨가 이어지겠습니다.");
            case AUTUMN -> (tomorrowWeather == WeatherType.RAIN)
                    ? "내일은 선선한 가을비가 내릴 전망입니다."
                    : "내일은 맑은 하늘 아래 가을바람과 낙엽이 휘날리겠습니다.";
            case WINTER -> (tomorrowWeather == WeatherType.SNOW)
                    ? "내일은 대설 특보! 눈이 두껍게 쌓일 예정이니 대비하세요!"
                    : "내일은 맑고 쌀쌀한 겨울 하늘이 펼쳐지겠습니다.";
        };

        Bukkit.broadcast(Component.text("[기상청 뉴스] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(plainBold(currentSeason.label + " " + dayInSeason + "일차", currentSeason.color))
                .append(plain(" | 오늘: " + todayWeather.label + " · " + forecastLine, NamedTextColor.WHITE)));
    }

    private WeatherType rollWeatherFor(Season season) {
        double r = ThreadLocalRandom.current().nextDouble();
        return switch (season) {
            case SPRING -> (r < 0.28) ? WeatherType.RAIN : WeatherType.CLEAR;
            case SUMMER -> (r < 0.25) ? WeatherType.STORM : (r < 0.45 ? WeatherType.RAIN : WeatherType.CLEAR);
            case AUTUMN -> (r < 0.25) ? WeatherType.RAIN : WeatherType.CLEAR;
            case WINTER -> (r < 0.45) ? WeatherType.SNOW : WeatherType.CLEAR;
        };
    }

    private void applyWeatherToWorld(World world, WeatherType type) {
        int dur = 24000;
        switch (type) {
            case CLEAR, SNOW -> {
                // 겨울 SNOW는 비 방울 대신 순수 눈 파티클 + 실제 적설로 연출
                world.setStorm(false);
                world.setThundering(false);
                world.setWeatherDuration(dur);
            }
            case RAIN -> {
                world.setStorm(true);
                world.setThundering(false);
                world.setWeatherDuration(dur);
            }
            case STORM -> {
                world.setStorm(true);
                world.setThundering(true);
                world.setWeatherDuration(dur);
                world.setThunderDuration(dur);
            }
        }
    }

    private boolean isDryBiome(Location loc) {
        String key = loc.getBlock().getBiome().getKey().getKey().toUpperCase(Locale.ROOT);
        return key.contains("DESERT") || key.contains("BADLANDS") || key.contains("SAVANNA");
    }

    private void spawnSeasonAmbient(Player player) {
        Location loc = player.getLocation();
        World w = loc.getWorld();
        if (w == null || isExcludedWorld(w)) return;
        // 동굴·완전 실내 생략
        if (loc.getBlock().getLightFromSky() < 6) return;
        long timeOfDay = w.getTime() % 24000L;
        boolean isNight = timeOfDay >= 12500L && timeOfDay <= 23500L;

        switch (currentSeason) {
            case SPRING -> {
                if (todayWeather == WeatherType.CLEAR) {
                    player.spawnParticle(Particle.CHERRY_LEAVES, loc.clone().add(0, 7.0, 0), 14, 12.0, 3.5, 12.0, 0.015);
                    if (tickCounter % 2 == 0) {
                        player.spawnParticle(Particle.SPORE_BLOSSOM_AIR, loc.clone().add(0, 4.5, 0), 10, 10.0, 2.5, 10.0, 0.01);
                    }
                }
            }
            case SUMMER -> {
                if (todayWeather == WeatherType.CLEAR) {
                    if (isNight) {
                        // 여름 밤 반딧불이 (네이티브 FIREFLY 파티클!)
                        if (tickCounter % 2 == 0) {
                            player.spawnParticle(Particle.FIREFLY, loc.clone().add(0, 2.5, 0), 14, 14.0, 2.5, 14.0, 0.02);
                        }
                    } else if (tickCounter % 4 == 0) {
                        player.spawnParticle(Particle.END_ROD, loc.clone().add(0, 5.5, 0), 4, 14.0, 3.0, 14.0, 0.005);
                    }
                }
            }
            case AUTUMN -> {
                // 진짜 팔랑팔랑 떨어지는 단풍 3색 낙엽 (네이티브 TINTED_LEAVES!)
                Color amber = Color.fromRGB(230, 110, 30);
                Color gold = Color.fromRGB(232, 178, 40);
                Color crimson = Color.fromRGB(184, 58, 26);
                player.spawnParticle(Particle.TINTED_LEAVES, loc.clone().add(0, 7.5, 0), 12, 13.0, 3.5, 13.0, 0.02, amber);
                player.spawnParticle(Particle.TINTED_LEAVES, loc.clone().add(0, 8.0, 0), 10, 14.0, 3.5, 14.0, 0.02, gold);
                if (tickCounter % 2 == 0) {
                    player.spawnParticle(Particle.TINTED_LEAVES, loc.clone().add(0, 7.0, 0), 8, 12.0, 3.5, 12.0, 0.02, crimson);
                }
            }
            case WINTER -> {
                if (isDryBiome(loc)) return;
                if (todayWeather == WeatherType.SNOW) {
                    BlockData snowBlockData = Material.SNOW_BLOCK.createBlockData();
                    // 자연스럽게 떨어지는 3단 눈송이 레이어 (정지형 DUST 공 제거로 자연스러움 + 성능 최적화!)
                    player.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 7.0, 0), 32, 11.0, 4.0, 11.0, 0.02);
                    player.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 10.5, 0), 42, 18.0, 5.0, 18.0, 0.025);
                    player.spawnParticle(Particle.WHITE_ASH, loc.clone().add(0, 6.0, 0), 28, 14.0, 4.0, 14.0, 0.03);
                    if (tickCounter % 2 == 0) {
                        player.spawnParticle(Particle.FALLING_DUST, loc.clone().add(0, 9.0, 0), 18, 14.0, 3.0, 14.0, 0.0, snowBlockData);
                    }
                } else if (tickCounter % 2 == 0) {
                    player.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 7.5, 0), 8, 14.0, 4.0, 14.0, 0.015);
                }
            }
        }
    }

    private void processSnowDynamics(World world) {
        if (!enableSnowPiling || isExcludedWorld(world)) return;
        boolean shouldPile = (currentSeason == Season.WINTER && todayWeather == WeatherType.SNOW);
        // 봄뿐 아니라 여름/가을에도 미방문 청크의 잔설을 자연스럽게 해빙!
        boolean shouldMelt = (currentSeason != Season.WINTER);
        if (!shouldPile && !shouldMelt) return;

        int rate = (shouldMelt && currentSeason != Season.SPRING)
                ? Math.max(16, snowBlocksPerSecond / 2)
                : snowBlocksPerSecond;
        int nearSamples = Math.max(8, rate / 3);
        int farSamples = Math.max(12, rate - nearSamples);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        for (Player p : world.getPlayers()) {
            int px = p.getLocation().getBlockX();
            int pz = p.getLocation().getBlockZ();
            int total = nearSamples + farSamples;
            for (int i = 0; i < total; i++) {
                int radius = (i < nearSamples) ? 20 : snowPileRadius;
                int x = px + rng.nextInt(-radius, radius + 1);
                int z = pz + rng.nextInt(-radius, radius + 1);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;

                Block top = world.getHighestBlockAt(x, z);
                Block above = top.getRelative(BlockFace.UP);

                if (shouldPile) {
                    if (isDryBiome(top.getLocation())) continue;
                    if (top.getType() == Material.SNOW && top.getBlockData() instanceof Snow snow) {
                        if (snow.getLayers() < maxSnowLayers) {
                            snow.setLayers(snow.getLayers() + 1);
                            top.setBlockData(snow, false);
                        }
                    } else if (above.getType() == Material.SNOW && above.getBlockData() instanceof Snow snow) {
                        if (snow.getLayers() < maxSnowLayers) {
                            snow.setLayers(snow.getLayers() + 1);
                            above.setBlockData(snow, false);
                        }
                    } else if (isNaturalSnowSurface(top.getType()) && above.getType().isAir()) {
                        above.setType(Material.SNOW, false);
                    }
                } else {
                    Block snowBlk = (top.getType() == Material.SNOW) ? top
                            : (above.getType() == Material.SNOW ? above : null);
                    if (snowBlk != null && snowBlk.getBlockData() instanceof Snow snow) {
                        if (snow.getLayers() > 1) {
                            snow.setLayers(snow.getLayers() - 1);
                            snowBlk.setBlockData(snow, false);
                        } else {
                            snowBlk.setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
    }

    private boolean isNaturalSnowSurface(Material m) {
        if (m.name().endsWith("_LEAVES")) return true;
        return switch (m) {
            case GRASS_BLOCK, DIRT, COARSE_DIRT, PODZOL, ROOTED_DIRT,
                 MOSS_BLOCK, MYCELIUM, MUD,
                 STONE, DEEPSLATE, ANDESITE, DIORITE, GRANITE, TUFF, CALCITE,
                 GRAVEL, SAND, RED_SAND, SNOW_BLOCK -> true;
            default -> false;
        };
    }

    // =========================================================================
    // 접속 / 종료
    // =========================================================================

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        applyDisplayIdentity(p);
        setupPlayerHud(p);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        clearLantern(p);
        activeWarmups.remove(p.getUniqueId());
        playerBoards.remove(p.getUniqueId());
    }

    // =========================================================================
    // 명령어 처리
    // =========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("인게임 플레이어만 사용할 수 있는 명령어입니다."));
            return true;
        }

        switch (name) {
            case "메뉴" -> openLifeMenuGui(player);
            case "랜턴" -> {
                PlayerProfile prof = getProfile(player.getUniqueId());
                prof.lanternEnabled = !prof.lanternEnabled;
                dataDirty = true;
                if (!prof.lanternEnabled) clearLantern(player);
                player.playSound(player.getLocation(), Sound.BLOCK_LEVER_CLICK, 0.7f, prof.lanternEnabled ? 1.3f : 0.8f);
                player.sendMessage(Component.text("[자동 랜턴] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(plain(prof.lanternEnabled ? "켜졌습니다! (야간 투시 적용 시 자동 대기)" : "꺼졌습니다.",
                                prof.lanternEnabled ? NamedTextColor.GREEN : NamedTextColor.GRAY)));
            }
            case "닉네임" -> {
                if (args.length == 0) {
                    player.sendMessage(errorMsg("사용법: /닉네임 <원하는닉네임> 또는 /닉네임 초기화"));
                    return true;
                }
                PlayerProfile prof = getProfile(player.getUniqueId());
                if (args[0].equals("초기화") || args[0].equalsIgnoreCase("reset")) {
                    prof.nickname = null;
                    dataDirty = true;
                    applyDisplayIdentity(player);
                    player.sendMessage(plain("[닉네임] 원래 아이디로 초기화했습니다.", NamedTextColor.YELLOW));
                    return true;
                }
                String raw = args[0].trim();
                if (raw.length() < 1 || raw.length() > 12) {
                    player.sendMessage(errorMsg("닉네임은 1~12글자 사이로 입력해 주세요."));
                    return true;
                }
                prof.nickname = raw;
                dataDirty = true;
                applyDisplayIdentity(player);
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
                player.sendMessage(Component.text("[닉네임 변경] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(plain("이제 ", NamedTextColor.WHITE))
                        .append(plainBold(raw, NamedTextColor.AQUA))
                        .append(plain("(으)로 표시됩니다!", NamedTextColor.WHITE)));
            }
            case "칭호" -> openTitleGui(player);
            case "칭호관리" -> handleTitleAdmin(player, args);
            case "정보" -> {
                PlayerProfile prof = getProfile(player.getUniqueId());
                prof.hudEnabled = !prof.hudEnabled;
                dataDirty = true;
                setupPlayerHud(player);
                player.sendMessage(Component.text("[정보 HUD] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .append(plain(prof.hudEnabled ? "오른쪽 정보창을 켰습니다." : "오른쪽 정보창을 껐습니다.", NamedTextColor.WHITE)));
            }
            case "스폰설정" -> {
                if (!player.hasPermission("serverlife.admin")) {
                    player.sendMessage(errorMsg("OP 전용 명령어입니다."));
                    return true;
                }
                spawnLocation = player.getLocation().clone();
                dataDirty = true;
                player.sendMessage(Component.text("[스폰 설정] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(plain("현재 위치를 마을 스폰으로 저장했습니다!", NamedTextColor.WHITE)));
            }
            case "스폰" -> {
                Location target = (spawnLocation != null) ? spawnLocation : player.getWorld().getSpawnLocation();
                startTeleportWarmup(player, target, null, "마을 스폰");
            }
            case "홈설정" -> {
                if (isExcludedWorld(player.getWorld())) {
                    player.sendMessage(errorMsg("던전 등 특수 월드에서는 홈을 저장할 수 없습니다!"));
                    return true;
                }
                PlayerProfile prof = getProfile(player.getUniqueId());
                prof.homeLocation = player.getLocation().clone();
                dataDirty = true;
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.2f);
                player.sendMessage(Component.text("[홈 설정] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .append(plain("현재 위치를 내 홈으로 저장했습니다!", NamedTextColor.WHITE)));
            }
            case "홈" -> {
                PlayerProfile prof = getProfile(player.getUniqueId());
                if (prof.homeLocation == null || prof.homeLocation.getWorld() == null) {
                    player.sendMessage(errorMsg("저장된 홈이 없습니다! 먼저 /홈설정 으로 지정해 주세요."));
                    return true;
                }
                startTeleportWarmup(player, prof.homeLocation, null, "내 홈");
            }
            case "tpa" -> handleTpaSend(player, args);
            case "수락" -> handleTpaAccept(player);
            case "거절" -> handleTpaDeny(player);
            case "계절관리" -> handleSeasonAdmin(player, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void handleTpaSend(Player sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(errorMsg("사용법: /tpa <플레이어이름>"));
            return;
        }
        Player target = findPlayerByNameOrNick(args[0]);
        if (target == null) {
            sender.sendMessage(errorMsg("'" + args[0] + "' 플레이어를 찾을 수 없습니다."));
            return;
        }
        if (target.equals(sender)) {
            sender.sendMessage(errorMsg("자기 자신에게는 요청할 수 없습니다."));
            return;
        }

        long expires = System.currentTimeMillis() + tpaExpireSec * 1000L;
        pendingTpa.put(target.getUniqueId(), new TpaRequest(sender.getUniqueId(), expires));

        sender.sendMessage(Component.text("[TPA] ", NamedTextColor.AQUA, TextDecoration.BOLD)
                .append(plain(getDisplayNick(target) + "님에게 이동 요청을 보냈습니다. (" + tpaExpireSec + "초 유효)", NamedTextColor.WHITE)));
        target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.2f);
        target.sendMessage(Component.text("[TPA 요청] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(plainBold(getDisplayNick(sender), NamedTextColor.YELLOW))
                .append(plain("님이 이동을 요청했습니다! ", NamedTextColor.WHITE))
                .append(plainBold("/수락", NamedTextColor.GREEN))
                .append(plain(" 또는 ", NamedTextColor.GRAY))
                .append(plainBold("/거절", NamedTextColor.RED)));
    }

    private void handleTpaAccept(Player target) {
        TpaRequest req = pendingTpa.remove(target.getUniqueId());
        if (req == null || System.currentTimeMillis() >= req.expiresAt) {
            target.sendMessage(errorMsg("받은 이동 요청이 없거나 만료되었습니다."));
            return;
        }
        Player requester = Bukkit.getPlayer(req.requesterId);
        if (requester == null || !requester.isOnline()) {
            target.sendMessage(errorMsg("요청을 보낸 플레이어가 오프라인입니다."));
            return;
        }
        target.sendMessage(plain("[TPA] " + getDisplayNick(requester) + "님의 이동 요청을 수락했습니다!", NamedTextColor.GREEN));
        startTeleportWarmup(requester, null, target.getUniqueId(), getDisplayNick(target) + "님 위치");
    }

    private void handleTpaDeny(Player target) {
        TpaRequest req = pendingTpa.remove(target.getUniqueId());
        if (req == null) {
            target.sendMessage(errorMsg("거절할 이동 요청이 없습니다."));
            return;
        }
        target.sendMessage(plain("[TPA] 이동 요청을 거절했습니다.", NamedTextColor.YELLOW));
        Player requester = Bukkit.getPlayer(req.requesterId);
        if (requester != null && requester.isOnline()) {
            requester.sendMessage(errorMsg(getDisplayNick(target) + "님이 이동 요청을 거절했습니다."));
        }
    }

    private void handleTitleAdmin(Player admin, String[] args) {
        if (!admin.hasPermission("serverlife.admin")) {
            admin.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return;
        }
        if (args.length < 2) {
            admin.sendMessage(errorMsg("사용법: /칭호관리 <전체지급|초기화> <플레이어>"));
            return;
        }
        Player target = findPlayerByNameOrNick(args[1]);
        if (target == null) {
            admin.sendMessage(errorMsg("플레이어를 찾을 수 없습니다."));
            return;
        }
        PlayerProfile prof = getProfile(target.getUniqueId());
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "전체지급", "giveall" -> {
                for (TitleDef d : TitleDef.values()) prof.unlockedTitles.add(d.name());
                dataDirty = true;
                admin.sendMessage(plain("[칭호관리] " + getDisplayNick(target) + "님에게 모든 칭호를 해금했습니다!", NamedTextColor.GREEN));
            }
            case "초기화", "reset" -> {
                prof.unlockedTitles.clear();
                prof.equippedTitle = null;
                dataDirty = true;
                applyDisplayIdentity(target);
                admin.sendMessage(plain("[칭호관리] " + getDisplayNick(target) + "님의 칭호를 초기화했습니다.", NamedTextColor.YELLOW));
            }
            default -> admin.sendMessage(errorMsg("사용법: /칭호관리 <전체지급|초기화> <플레이어>"));
        }
    }

    private void handleSeasonAdmin(Player admin, String[] args) {
        if (!admin.hasPermission("serverlife.admin")) {
            admin.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return;
        }
        World w = getSeasonWorld();
        if (w == null) return;
        if (args.length == 0) {
            admin.sendMessage(errorMsg("사용법: /계절관리 <봄|여름|가을|겨울|다음날|맑음|비|폭우|눈|예보>"));
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "봄", "spring" -> setSeasonForced(w, Season.SPRING);
            case "여름", "summer" -> setSeasonForced(w, Season.SUMMER);
            case "가을", "autumn" -> setSeasonForced(w, Season.AUTUMN);
            case "겨울", "winter" -> setSeasonForced(w, Season.WINTER);
            case "다음날", "nextday" -> advanceSeasonDay(w, true);
            case "맑음", "clear" -> {
                todayWeather = WeatherType.CLEAR;
                applyWeatherToWorld(w, todayWeather);
                syncSeasonToWorldPdc(w);
                dataDirty = true;
                admin.sendMessage(plain("[계절관리] 날씨를 '맑음'으로 변경했습니다.", NamedTextColor.GREEN));
            }
            case "비", "rain" -> {
                todayWeather = WeatherType.RAIN;
                applyWeatherToWorld(w, todayWeather);
                syncSeasonToWorldPdc(w);
                dataDirty = true;
                admin.sendMessage(plain("[계절관리] 날씨를 '비/소나기'로 변경했습니다.", NamedTextColor.AQUA));
            }
            case "폭우", "storm" -> {
                todayWeather = WeatherType.STORM;
                applyWeatherToWorld(w, todayWeather);
                syncSeasonToWorldPdc(w);
                dataDirty = true;
                admin.sendMessage(plain("[계절관리] 날씨를 '폭우와 천둥'으로 변경했습니다.", NamedTextColor.BLUE));
            }
            case "눈", "snow" -> {
                todayWeather = WeatherType.SNOW;
                applyWeatherToWorld(w, todayWeather);
                syncSeasonToWorldPdc(w);
                dataDirty = true;
                admin.sendMessage(plain("[계절관리] 날씨를 '함박눈'으로 변경했습니다. (겨울이면 눈이 쌓입니다)", NamedTextColor.WHITE));
            }
            case "예보", "news" -> {
                Season nextS = (dayInSeason == daysPerSeason) ? currentSeason.next() : currentSeason;
                broadcastWeatherNews(nextS);
            }
            default -> admin.sendMessage(errorMsg("사용법: /계절관리 <봄|여름|가을|겨울|다음날|맑음|비|폭우|눈|예보>"));
        }
    }

    private void setSeasonForced(World w, Season season) {
        currentSeason = season;
        dayInSeason = 1;
        todayWeather = rollWeatherFor(season);
        tomorrowWeather = rollWeatherFor(season);
        applyWeatherToWorld(w, todayWeather);
        syncSeasonToWorldPdc(w);
        dataDirty = true;
        Bukkit.broadcast(Component.text("[계절 변경] ", season.color, TextDecoration.BOLD)
                .append(plain("현재 계절이 ", NamedTextColor.WHITE))
                .append(plainBold(season.label + " 1일차 (" + todayWeather.label + ")", season.color))
                .append(plain("(으)로 전환되었습니다!", NamedTextColor.WHITE)));
    }

    private Player findPlayerByNameOrNick(String input) {
        Player exact = Bukkit.getPlayerExact(input);
        if (exact != null) return exact;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().equalsIgnoreCase(input) || getDisplayNick(p).equalsIgnoreCase(input)) {
                return p;
            }
        }
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("tpa") && args.length == 1) {
            List<String> list = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                list.add(getDisplayNick(p));
            }
            return list;
        }
        if (!sender.hasPermission("serverlife.admin")) return List.of();
        if (name.equals("계절관리") && args.length == 1) {
            return List.of("봄", "여름", "가을", "겨울", "다음날", "맑음", "비", "폭우", "눈", "예보");
        }
        if (name.equals("칭호관리")) {
            if (args.length == 1) return List.of("전체지급", "초기화");
            if (args.length == 2) {
                List<String> list = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) list.add(p.getName());
                return list;
            }
        }
        return List.of();
    }

    // =========================================================================
    // 공통 도우미 & 내부 데이터 모델
    // =========================================================================

    private ItemStack makeIcon(Material mat, Component title, List<Component> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(title);
            if (!lore.isEmpty()) meta.lore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private Component plain(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private Component plainBold(String text, NamedTextColor color) {
        return Component.text(text, color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false);
    }

    private Component errorMsg(String msg) {
        return Component.text("[오류] " + msg, NamedTextColor.RED);
    }

    private enum StatType {
        MINE, HARVEST, CHOP, FISH, EAT, PLAY_MIN, KILL
    }

    private enum TitleDef {
        PASSIONATE_MINER("열정적인 광부", "열정적임", NamedTextColor.GOLD, Material.IRON_PICKAXE, StatType.MINE, 500, "광석·돌 500회 채굴"),
        DEEPSLATE_EXPLORER("심층암 탐험가", "심연의 빛", NamedTextColor.DARK_AQUA, Material.DIAMOND_PICKAXE, StatType.MINE, 3000, "광석·돌 3,000회 채굴"),
        HONEST_FARMER("정직한 농부", "싱그러움", NamedTextColor.GREEN, Material.WHEAT, StatType.HARVEST, 300, "성숙 작물 300회 수확"),
        HEALING_FARMER("힐링 농부", "평온함", NamedTextColor.DARK_GREEN, Material.GOLDEN_CARROT, StatType.HARVEST, 2000, "성숙 작물 2,000회 수확"),
        FOREST_KEEPER("숲지기", "자연의 숨결", NamedTextColor.DARK_GREEN, Material.OAK_SAPLING, StatType.CHOP, 300, "원목 300회 벌목"),
        LUMBER_MASTER("벌목의 달인", "숲의 축복", NamedTextColor.LIGHT_PURPLE, Material.CHERRY_SAPLING, StatType.CHOP, 1500, "원목 1,500회 벌목"),
        MASTER_ANGLER("강태공", "세련됨", NamedTextColor.AQUA, Material.FISHING_ROD, StatType.FISH, 100, "물고기 100회 낚시"),
        LEVIATHAN_LORD("대어의 주인", "황금 물결", NamedTextColor.YELLOW, Material.HEART_OF_THE_SEA, StatType.FISH, 500, "물고기 500회 낚시"),
        GOURMET("미식가", "포근함", NamedTextColor.YELLOW, Material.COOKED_BEEF, StatType.EAT, 200, "음식 200회 섭취"),
        UNYIELDING("불굴의 생존자", "강인함", NamedTextColor.WHITE, Material.TOTEM_OF_UNDYING, StatType.PLAY_MIN, 180, "누적 3시간(180분) 생존"),
        MONSTER_HUNTER("몬스터 사냥꾼", "날카로움", NamedTextColor.LIGHT_PURPLE, Material.IRON_SWORD, StatType.KILL, 300, "몬스터 300마리 처치"),
        SLAYER("학살자", "위압감", NamedTextColor.DARK_RED, Material.NETHERITE_SWORD, StatType.KILL, 1500, "몬스터 1,500마리 처치");

        final String titleName;
        final String auraName;
        final NamedTextColor color;
        final Material icon;
        final StatType statType;
        final int targetCount;
        final String condText;

        TitleDef(String titleName, String auraName, NamedTextColor color, Material icon,
                 StatType statType, int targetCount, String condText) {
            this.titleName = titleName;
            this.auraName = auraName;
            this.color = color;
            this.icon = icon;
            this.statType = statType;
            this.targetCount = targetCount;
            this.condText = condText;
        }

        static TitleDef fromName(String raw) {
            if (raw == null || raw.isBlank()) return null;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    private enum Season {
        SPRING("봄", NamedTextColor.LIGHT_PURPLE),
        SUMMER("여름", NamedTextColor.AQUA),
        AUTUMN("가을", NamedTextColor.GOLD),
        WINTER("겨울", NamedTextColor.WHITE);

        final String label;
        final NamedTextColor color;

        Season(String label, NamedTextColor color) {
            this.label = label;
            this.color = color;
        }

        Season next() {
            Season[] vals = values();
            return vals[(ordinal() + 1) % vals.length];
        }

        static Season fromName(String raw) {
            if (raw == null) return SPRING;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return SPRING;
            }
        }
    }

    private enum WeatherType {
        CLEAR("맑음"),
        RAIN("비/소나기"),
        STORM("폭우와 천둥"),
        SNOW("함박눈");

        final String label;

        WeatherType(String label) {
            this.label = label;
        }

        static WeatherType fromName(String raw) {
            if (raw == null) return CLEAR;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return CLEAR;
            }
        }
    }

    private static final class PlayerProfile {
        String nickname;
        TitleDef equippedTitle;
        final Set<String> unlockedTitles = new HashSet<>();
        boolean lanternEnabled = false;
        boolean hudEnabled = true;
        int mined = 0;
        int harvested = 0;
        int chopped = 0;
        int fished = 0;
        int eaten = 0;
        int killed = 0;
        int playMinutes = 0;
        Location homeLocation;
    }

    private static final class WarmupSession {
        final Location startLoc;
        final Location fixedDest;
        final UUID targetPlayerId;
        final String label;
        int secondsLeft;

        WarmupSession(Location startLoc, Location fixedDest, UUID targetPlayerId, String label, int secondsLeft) {
            this.startLoc = startLoc;
            this.fixedDest = fixedDest;
            this.targetPlayerId = targetPlayerId;
            this.label = label;
            this.secondsLeft = secondsLeft;
        }
    }

    private record TpaRequest(UUID requesterId, long expiresAt) {
    }

    private record GraveData(String id, UUID owner, String ownerName, String worldName,
                             int x, int y, int z, List<ItemStack> items) {
    }

    private void openLifeMenuGui(Player player) {
        MenuGuiHolder holder = new MenuGuiHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, plainBold("✦ 서버 생활 통합 메뉴 ✦", NamedTextColor.GOLD));
        holder.setInventory(inv);
        renderLifeMenuGui(inv, player);
        player.openInventory(inv);
    }

    private void renderLifeMenuGui(Inventory inv, Player player) {
        ItemStack black = makeIcon(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
        ItemStack gold = makeIcon(Material.YELLOW_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, black);
        inv.setItem(0, gold);
        inv.setItem(8, gold);
        inv.setItem(18, gold);
        inv.setItem(26, gold);

        PlayerProfile prof = getProfile(player.getUniqueId());
        inv.setItem(10, makeIcon(Material.NAME_TAG, plainBold("칭호 & 오라 관리", NamedTextColor.GOLD), List.of(
                plain("장착 중: " + (prof.equippedTitle != null ? "[" + prof.equippedTitle.titleName + "]" : "없음"), NamedTextColor.YELLOW),
                plain("해금 수: " + prof.unlockedTitles.size() + " / " + TitleDef.values().length, NamedTextColor.GRAY),
                Component.empty(),
                plain("▶ 클릭하여 칭호 창 열기", NamedTextColor.GREEN)
        )));
        inv.setItem(11, makeIcon(prof.lanternEnabled ? Material.LANTERN : Material.SOUL_LANTERN,
                plainBold("자동 랜턴: " + (prof.lanternEnabled ? "켜짐" : "꺼짐"), prof.lanternEnabled ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                List.of(
                        plain("어두운 곳에서 주변을 밝히는 가상 랜턴입니다.", NamedTextColor.GRAY),
                        plain("▶ 클릭하여 ON / OFF 전환", NamedTextColor.YELLOW)
                )));
        inv.setItem(12, makeIcon(prof.hudEnabled ? Material.SPYGLASS : Material.TINTED_GLASS,
                plainBold("우측 정보 HUD: " + (prof.hudEnabled ? "켜짐" : "꺼짐"), prof.hudEnabled ? NamedTextColor.AQUA : NamedTextColor.GRAY),
                List.of(
                        plain("계절·날씨·시각·좌표·오라를 표시합니다.", NamedTextColor.GRAY),
                        plain("▶ 클릭하여 ON / OFF 전환", NamedTextColor.YELLOW)
                )));
        inv.setItem(14, makeIcon(Material.RED_BED, plainBold("내 홈 이동 / 저장", NamedTextColor.GREEN), List.of(
                plain(prof.homeLocation != null ? "홈이 저장되어 있습니다." : "아직 저장된 홈이 없습니다.", NamedTextColor.GRAY),
                Component.empty(),
                plain("▶ 좌클릭: 내 홈으로 이동 (/홈)", NamedTextColor.GREEN),
                plain("▶ Shift+클릭: 현재 위치를 홈으로 저장", NamedTextColor.YELLOW)
        )));
        inv.setItem(15, makeIcon(Material.COMPASS, plainBold("마을 스폰 이동", NamedTextColor.AQUA), List.of(
                plain("마을 중앙 NPC 광장으로 이동합니다.", NamedTextColor.GRAY),
                plain("▶ 클릭하여 5초 뒤 스폰 이동 (/스폰)", NamedTextColor.GREEN)
        )));
        inv.setItem(16, makeIcon(Material.CLOCK, plainBold("기상청 · " + currentSeason.label + " " + dayInSeason + "일차", currentSeason.color), List.of(
                plain("오늘 날씨: " + todayWeather.label, NamedTextColor.WHITE),
                plain("내일 예보: " + tomorrowWeather.label, NamedTextColor.AQUA),
                plain("※ 계절은 상점·주식 뉴스와 자동 연계됩니다!", NamedTextColor.GOLD)
        )));
        inv.setItem(22, makeIcon(Material.BARRIER, plainBold("닫기", NamedTextColor.RED), List.of()));
    }

    private void handleMenuGuiClick(Player player, int slot, boolean shift) {
        PlayerProfile prof = getProfile(player.getUniqueId());
        switch (slot) {
            case 10 -> openTitleGui(player);
            case 11 -> {
                prof.lanternEnabled = !prof.lanternEnabled;
                dataDirty = true;
                if (!prof.lanternEnabled) clearLantern(player);
                player.playSound(player.getLocation(), Sound.BLOCK_LEVER_CLICK, 0.7f, prof.lanternEnabled ? 1.3f : 0.8f);
                renderLifeMenuGui(player.getOpenInventory().getTopInventory(), player);
            }
            case 12 -> {
                prof.hudEnabled = !prof.hudEnabled;
                dataDirty = true;
                setupPlayerHud(player);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
                renderLifeMenuGui(player.getOpenInventory().getTopInventory(), player);
            }
            case 14 -> {
                if (shift) {
                    if (isExcludedWorld(player.getWorld())) {
                        player.sendMessage(errorMsg("특수 월드에서는 홈을 저장할 수 없습니다!"));
                        return;
                    }
                    prof.homeLocation = player.getLocation().clone();
                    dataDirty = true;
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.2f);
                    player.sendMessage(Component.text("[홈 설정] ", NamedTextColor.GREEN, TextDecoration.BOLD)
                            .append(plain("현재 위치를 내 홈으로 저장했습니다!", NamedTextColor.WHITE)));
                    renderLifeMenuGui(player.getOpenInventory().getTopInventory(), player);
                } else {
                    player.closeInventory();
                    if (prof.homeLocation == null || prof.homeLocation.getWorld() == null) {
                        player.sendMessage(errorMsg("저장된 홈이 없습니다! Shift+클릭 또는 /홈설정 으로 지정하세요."));
                    } else {
                        startTeleportWarmup(player, prof.homeLocation, null, "내 홈");
                    }
                }
            }
            case 15 -> {
                player.closeInventory();
                Location target = (spawnLocation != null) ? spawnLocation : player.getWorld().getSpawnLocation();
                startTeleportWarmup(player, target, null, "마을 스폰");
            }
            case 22 -> player.closeInventory();
            default -> {
            }
        }
    }

    private static final class TitleGuiHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class MenuGuiHolder implements InventoryHolder {
        private Inventory inventory;

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
