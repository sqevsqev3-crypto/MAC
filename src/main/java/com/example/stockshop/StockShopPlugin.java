package com.example.stockshop;

import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MainHand;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * StockShopPlugin v2.0.0 - Paper 26.3 (Java 25)
 *
 * v5 통합 마스터 기획서 1단계 구현체:
 * 1. 외부 플러그인 없는 기본 주민 + TextDisplay 홀로그램 기반 "상점 주인 NPC" 시스템
 * 2. 5대 카테고리(농사 7 / 축산 10 / 광물 9 / 전리품 11 / 블럭 6 = 43종) + 특별 진열(겉날개 구매 전용)
 * 3. 한·미 테마별 대장주 5+5 (1/40 스케일, 보유 수량·평균 매수가·평가손익 계산)
 * 4. 매일 06:00 자동 변동(수면 스킵 포함): 개별 변동 + 전날 수요·공급 압력 + 테마 연동 뉴스 + 평균 회귀
 * 5. 매일 20:00 예고 찌라시(예고 뉴스 연계), 06:00 개장 벨 & 타이틀 & 속보 카드, 스파크라인 차트, 상태 뱃지
 * 6. OP 전용 "/상점편집" 인게임 GUI 편집기 (전 품목·겉날개·주식 수정, 손에 든 아이템 바로 추가/삭제, config.yml 즉시 저장)
 * 7. Vault / VaultUnlocked + EssentialsX 경제 안전 연동 (자체 화폐 백업 모드 지원)
 */
public final class StockShopPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    // 마인크래프트 시간 상수 (1일 = 24,000틱, 0틱 = 06:00, 14,000틱 = 20:00)
    private static final long TICKS_PER_DAY = 24_000L;
    private static final long EVENING_RUMOR_TICK = 14_000L;
    private static final long CLOCK_CHECK_INTERVAL_TICKS = 20L;
    private static final long AUTOSAVE_INTERVAL_TICKS = 1_200L;
    private static final long EDIT_SESSION_TIMEOUT_MS = 60_000L;

    // 스파크라인 그래프 문자 & 카테고리 진열대 슬롯 (7x3 = 21칸/페이지)
    private static final String[] SPARK_BLOCKS = {"▁", "▂", "▃", "▄", "▅", "▆", "▇", "█"};
    private static final int[] CATEGORY_SHOWCASE_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34
    };
    private static final ShopCategory[] MAIN_CATEGORIES = {
            ShopCategory.FARM, ShopCategory.LIVESTOCK, ShopCategory.MINERAL, ShopCategory.LOOT, ShopCategory.BLOCK
    };

    // PersistentDataContainer 키 (NPC 및 홀로그램 라벨 식별 + ServerLife 계절 연동)
    private NamespacedKey npcTagKey;
    private NamespacedKey npcLabelOwnerKey;
    private NamespacedKey serverLifeSeasonKey;

    // 전역 설정
    private String targetWorldName = "world";
    private boolean requireVault = true;
    private boolean useVaultFormat = false;
    private String currencyUnit = "원";
    private long internalStartingBalance = 5_000L;

    private boolean allowUserCommand = false;
    private String npcDisplayName = "상점 주인";
    private String npcSubtitle = "우클릭으로 시세 상점 · 주식 열기";
    private String npcSkinName = "";
    private String npcSkinTexture = "";
    private String npcSkinSignature = "";

    private double meanReversionStrength = 0.22;
    private double supplyDemandMaxImpact = 0.20;
    private double shopVolumeSensitivity = 120.0;
    private double stockVolumeSensitivity = 25.0;
    private double newsChance = 0.62;
    private boolean rumorEnabled = true;
    private double rumorChance = 0.70;
    private double rumorAccuracy = 0.70;
    private int historyLength = 7;
    private boolean broadcastUpdate = true;

    private boolean stocksEnabled = true;
    private double stockSellFeeRate = 0.025;
    private int maxSharesPerStock = 50;
    private boolean lockBuyAfterRumor = true;
    private long lockBuyAfterNewsTicks = 1_200L;
    private boolean lockBuyEntireNewsDay = false;

    // 런타임 상태
    private boolean usingVault = false;
    private boolean initialized = false;
    private boolean dataDirty = false;

    private final Map<String, ShopItem> shopItems = new LinkedHashMap<>();
    private final List<ShopItem> itemOrder = new ArrayList<>();
    private final Map<String, StockEntry> stocks = new LinkedHashMap<>();
    private final List<StockEntry> stockOrder = new ArrayList<>();
    private final Map<String, NewsEvent> newsPool = new LinkedHashMap<>();

    private final Map<UUID, Long> internalBalances = new HashMap<>();
    private final Map<UUID, Map<String, StockHolding>> portfolios = new HashMap<>();
    private final Map<UUID, EditSession> pendingEdits = new ConcurrentHashMap<>();

    // 일일 시장 상태
    private long lastProcessedDay = -1L;
    private long lastRumorDay = -1L;
    private String currentNewsKey = "CALM";
    private String pendingRumorNewsKey = "";
    private boolean pendingRumorAccurate = false;
    private String pendingRumorText = "";

    // 영속 파일 (plugins/StockShop/data.yml)
    private File dataFile;
    private FileConfiguration dataConfig;

    // 스케줄러 참조
    private BukkitTask clockTask;
    private BukkitTask saveTask;

    // =========================================================================
    // 플러그인 생명주기
    // =========================================================================

    @Override
    public void onEnable() {
        npcTagKey = new NamespacedKey(this, "shop_npc");
        npcLabelOwnerKey = new NamespacedKey(this, "shop_npc_label_owner");
        serverLifeSeasonKey = new NamespacedKey("serverlife", "current_season");

        saveDefaultConfig();
        loadSettings();

        // Vault / VaultUnlocked + EssentialsX 등 외부 경제 플러그인 연동
        usingVault = setupEconomy();
        if (!usingVault && requireVault) {
            getLogger().severe("============================================================");
            getLogger().severe("Vault(또는 VaultUnlocked)와 경제 플러그인(EssentialsX)을 찾지 못했습니다!");
            getLogger().severe("Paper 26.3 환경에서는 VaultUnlocked + EssentialsX 조합을 권장합니다.");
            getLogger().severe("자체 화폐로 임시 테스트하려면 config.yml의 economy.require-vault: false로 변경하세요.");
            getLogger().severe("============================================================");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!usingVault) {
            getLogger().warning("Vault 미연동 상태입니다. 자체 화폐(data.yml) 모드로 동작합니다.");
        }

        loadDataFile();
        loadNewsPool();
        loadShopItems();
        loadStocks();
        loadPortfolios();
        syncInitialDay();

        // 이벤트 및 명령어 등록
        getServer().getPluginManager().registerEvents(this, this);
        bindCommand("shop");
        bindCommand("market");
        bindCommand("shopedit");
        bindCommand("shopnpc");

        // 06:00 시세 갱신 & 20:00 예고 찌라시 체크 스케줄러 (1초마다)
        clockTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::checkMinecraftClockEvents,
                CLOCK_CHECK_INTERVAL_TICKS,
                CLOCK_CHECK_INTERVAL_TICKS
        );

        // 변경분 주기적 저장 (60초마다)
        saveTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::saveIfDirty,
                AUTOSAVE_INTERVAL_TICKS,
                AUTOSAVE_INTERVAL_TICKS
        );

        initialized = true;
        String ecoLabel = usingVault ? ("Vault → " + VaultEconomyBridge.getProviderName()) : "자체 화폐(data.yml)";
        getLogger().info("StockShop v2 활성화 완료! 경제: " + ecoLabel
                + " | 상점 품목: " + itemOrder.size() + "개"
                + " | 주식 종목: " + stockOrder.size() + "개"
                + " | 뉴스 템플릿: " + newsPool.size() + "개");
    }

    @Override
    public void onDisable() {
        if (clockTask != null) {
            clockTask.cancel();
            clockTask = null;
        }
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
        pendingEdits.clear();
        if (initialized) {
            saveDataNow();
            initialized = false;
        }
        if (usingVault) {
            VaultEconomyBridge.reset();
            usingVault = false;
        }
        getLogger().info("StockShop v2가 안전하게 종료되었습니다.");
    }

    private void bindCommand(String name) {
        var cmd = getCommand(name);
        if (cmd == null) {
            getLogger().warning("plugin.yml에서 명령어 '" + name + "'을(를) 찾을 수 없습니다.");
            return;
        }
        cmd.setExecutor(this);
        cmd.setTabCompleter(this);
    }

    // =========================================================================
    // Vault / VaultUnlocked 경제 브리지
    // =========================================================================

    private boolean setupEconomy() {
        try {
            Class.forName("net.milkbowl.vault.economy.Economy", false, getClass().getClassLoader());
        } catch (ClassNotFoundException | NoClassDefFoundError e) {
            return false;
        }
        return VaultEconomyBridge.hook();
    }

    private String getEconomyName() {
        return usingVault ? VaultEconomyBridge.getProviderName() : "자체 화폐 (Vault 미연동)";
    }

    private double getBalance(OfflinePlayer player) {
        if (usingVault) {
            return VaultEconomyBridge.getBalance(player);
        }
        return internalBalances.computeIfAbsent(player.getUniqueId(), ignored -> {
            dataDirty = true;
            return internalStartingBalance;
        });
    }

    private EconomyResult withdraw(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            return new EconomyResult(false, "잘못된 결제 금액입니다.");
        }
        if (usingVault) {
            return VaultEconomyBridge.withdraw(player, amount);
        }
        long cost = Math.round(amount);
        long current = Math.round(getBalance(player));
        if (current < cost) {
            return new EconomyResult(false, "잔고가 부족합니다.");
        }
        internalBalances.put(player.getUniqueId(), current - cost);
        dataDirty = true;
        return new EconomyResult(true, "");
    }

    private EconomyResult deposit(OfflinePlayer player, double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            return new EconomyResult(false, "잘못된 입금 금액입니다.");
        }
        if (usingVault) {
            return VaultEconomyBridge.deposit(player, amount);
        }
        long gain = Math.round(amount);
        long current = Math.round(getBalance(player));
        long updated = (gain > 0L && current > Long.MAX_VALUE - gain) ? Long.MAX_VALUE : (current + gain);
        internalBalances.put(player.getUniqueId(), updated);
        dataDirty = true;
        return new EconomyResult(true, "");
    }

    private record EconomyResult(boolean success, String errorMessage) {
    }

    /**
     * Vault / VaultUnlocked API 참조를 격리해 미설치 환경에서도 클래스 로딩 오류를 방지합니다.
     */
    private static final class VaultEconomyBridge {
        private static net.milkbowl.vault.economy.Economy economy;

        private VaultEconomyBridge() {
        }

        static boolean hook() {
            RegisteredServiceProvider<net.milkbowl.vault.economy.Economy> rsp =
                    Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
            if (rsp == null) {
                economy = null;
                return false;
            }
            economy = rsp.getProvider();
            return economy != null;
        }

        static void reset() {
            economy = null;
        }

        static String getProviderName() {
            return (economy != null && economy.getName() != null) ? economy.getName() : "Vault Economy";
        }

        static double getBalance(OfflinePlayer player) {
            return Math.max(0.0, economy.getBalance(player));
        }

        static String format(double amount) {
            return economy.format(amount);
        }

        static EconomyResult withdraw(OfflinePlayer player, double amount) {
            net.milkbowl.vault.economy.EconomyResponse res = economy.withdrawPlayer(player, amount);
            String msg = (res.errorMessage != null && !res.errorMessage.isBlank()) ? res.errorMessage : "출금 실패";
            return new EconomyResult(res.transactionSuccess(), msg);
        }

        static EconomyResult deposit(OfflinePlayer player, double amount) {
            net.milkbowl.vault.economy.EconomyResponse res = economy.depositPlayer(player, amount);
            String msg = (res.errorMessage != null && !res.errorMessage.isBlank()) ? res.errorMessage : "입금 실패";
            return new EconomyResult(res.transactionSuccess(), msg);
        }
    }

    // =========================================================================
    // 설정 및 영속 데이터 로드 / 저장
    // =========================================================================

    private void loadSettings() {
        FileConfiguration cfg = getConfig();
        targetWorldName = cfg.getString("world-name", "world");
        requireVault = cfg.getBoolean("economy.require-vault", true);
        useVaultFormat = cfg.getBoolean("currency.use-vault-format", false);
        currencyUnit = cfg.getString("currency.unit", "원");
        internalStartingBalance = Math.max(0L, cfg.getLong("currency.internal-starting-balance", 5_000L));

        allowUserCommand = cfg.getBoolean("npc.allow-user-command", false);
        npcDisplayName = cfg.getString("npc.display-name", "상점 주인");
        npcSubtitle = cfg.getString("npc.subtitle", "우클릭으로 시세 상점 · 주식 열기");
        npcSkinName = cfg.getString("npc.skin-name", "");
        npcSkinTexture = cfg.getString("npc.skin-texture", "");
        npcSkinSignature = cfg.getString("npc.skin-signature", "");

        meanReversionStrength = clamp(cfg.getDouble("market.mean-reversion-strength", 0.22), 0.0, 0.7);
        supplyDemandMaxImpact = clamp(cfg.getDouble("market.supply-demand-max-impact", 0.20), 0.0, 0.5);
        shopVolumeSensitivity = Math.max(1.0, cfg.getDouble("market.shop-volume-sensitivity", 120.0));
        stockVolumeSensitivity = Math.max(1.0, cfg.getDouble("market.stock-volume-sensitivity", 25.0));
        newsChance = clamp(cfg.getDouble("market.news-chance", 0.62), 0.0, 1.0);
        rumorEnabled = cfg.getBoolean("market.rumor-enabled", true);
        rumorChance = clamp(cfg.getDouble("market.rumor-chance", 0.70), 0.0, 1.0);
        rumorAccuracy = clamp(cfg.getDouble("market.rumor-accuracy", 0.70), 0.0, 1.0);
        historyLength = Math.max(3, Math.min(12, cfg.getInt("market.history-length", 7)));
        broadcastUpdate = cfg.getBoolean("market.broadcast-update", true);

        stocksEnabled = cfg.getBoolean("stocks.enabled", true);
        stockSellFeeRate = clamp(cfg.getDouble("stocks.sell-fee-rate", 0.025), 0.0, 0.25);
        maxSharesPerStock = Math.max(0, cfg.getInt("stocks.max-shares-per-stock", 50));
        lockBuyAfterRumor = cfg.getBoolean("stocks.lock-buy-after-rumor", true);
        lockBuyAfterNewsTicks = Math.max(0L, cfg.getLong("stocks.lock-buy-after-news-ticks", 1_200L));
        lockBuyEntireNewsDay = cfg.getBoolean("stocks.lock-buy-entire-news-day", false);
    }

    private void loadDataFile() {
        dataFile = new File(getDataFolder(), "data.yml");
        if (!dataFile.exists()) {
            try {
                File parent = dataFile.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    getLogger().warning("데이터 폴더 생성 실패: " + parent.getPath());
                }
                if (!dataFile.createNewFile()) {
                    getLogger().warning("data.yml 생성을 건너뛰었습니다.");
                }
            } catch (IOException e) {
                getLogger().log(Level.SEVERE, "data.yml 생성 중 오류 발생", e);
            }
        }

        dataConfig = YamlConfiguration.loadConfiguration(dataFile);
        lastProcessedDay = dataConfig.getLong("market.last-day", -1L);
        lastRumorDay = dataConfig.getLong("market.last-rumor-day", -1L);
        currentNewsKey = dataConfig.getString("market.current-news", "CALM");
        pendingRumorNewsKey = dataConfig.getString("market.pending-rumor-news", "");
        pendingRumorAccurate = dataConfig.getBoolean("market.pending-rumor-accurate", false);
        pendingRumorText = dataConfig.getString("market.pending-rumor-text", "");

        internalBalances.clear();
        if (!usingVault) {
            ConfigurationSection balSec = dataConfig.getConfigurationSection("balances");
            if (balSec != null) {
                for (String key : balSec.getKeys(false)) {
                    try {
                        internalBalances.put(UUID.fromString(key), Math.max(0L, balSec.getLong(key, 0L)));
                    } catch (IllegalArgumentException ignored) {
                        getLogger().warning("잘못된 UUID 무시됨: " + key);
                    }
                }
            }
        }
    }

    private void loadNewsPool() {
        newsPool.clear();
        ConfigurationSection newsSec = getConfig().getConfigurationSection("news");
        if (newsSec == null) {
            return;
        }

        for (String key : newsSec.getKeys(false)) {
            ConfigurationSection sec = newsSec.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            String title = sec.getString("title", key);
            String headline = sec.getString("headline", title);
            String rumor = sec.getString("rumor", "내일 아침 시장이 크게 출렁일 것 같습니다...");
            double allStocksBonus = clamp(sec.getDouble("all-stocks", 0.0), -0.5, 0.5);

            Map<ShopCategory, Double> categoryBonuses = new EnumMap<>(ShopCategory.class);
            ConfigurationSection catSec = sec.getConfigurationSection("item-categories");
            if (catSec != null) {
                for (String ck : catSec.getKeys(false)) {
                    ShopCategory cat = ShopCategory.fromName(ck);
                    if (cat != null) {
                        categoryBonuses.put(cat, clamp(catSec.getDouble(ck, 0.0), -0.5, 0.5));
                    }
                }
            }

            Map<String, Double> itemBonuses = new HashMap<>();
            ConfigurationSection itemSec = sec.getConfigurationSection("items");
            if (itemSec != null) {
                for (String ik : itemSec.getKeys(false)) {
                    itemBonuses.put(ik, clamp(itemSec.getDouble(ik, 0.0), -0.5, 0.5));
                }
            }

            Map<StockTheme, Double> themeBonuses = new EnumMap<>(StockTheme.class);
            ConfigurationSection themeSec = sec.getConfigurationSection("stock-themes");
            if (themeSec != null) {
                for (String tk : themeSec.getKeys(false)) {
                    StockTheme theme = StockTheme.fromName(tk);
                    if (theme != null) {
                        themeBonuses.put(theme, clamp(themeSec.getDouble(tk, 0.0), -0.5, 0.5));
                    }
                }
            }

            Map<StockRegion, Double> regionBonuses = new EnumMap<>(StockRegion.class);
            ConfigurationSection regSec = sec.getConfigurationSection("stock-regions");
            if (regSec != null) {
                for (String rk : regSec.getKeys(false)) {
                    StockRegion reg = StockRegion.fromName(rk);
                    if (reg != null) {
                        regionBonuses.put(reg, clamp(regSec.getDouble(rk, 0.0), -0.5, 0.5));
                    }
                }
            }

            Map<String, Double> stockBonuses = new HashMap<>();
            ConfigurationSection stkSec = sec.getConfigurationSection("stocks");
            if (stkSec != null) {
                for (String sk : stkSec.getKeys(false)) {
                    stockBonuses.put(sk, clamp(stkSec.getDouble(sk, 0.0), -0.5, 0.5));
                }
            }

            Set<String> seasons = new HashSet<>();
            for (String s : sec.getStringList("seasons")) {
                if (s != null && !s.isBlank()) {
                    seasons.add(s.toUpperCase(Locale.ROOT));
                }
            }

            newsPool.put(key, new NewsEvent(
                    key, title, headline, rumor,
                    categoryBonuses, itemBonuses, themeBonuses, regionBonuses, stockBonuses, allStocksBonus, seasons
            ));
        }
    }

    private void loadShopItems() {
        Map<String, ShopItem> snapshot = new HashMap<>(shopItems);
        shopItems.clear();
        itemOrder.clear();

        ConfigurationSection itemsSec = getConfig().getConfigurationSection("items");
        if (itemsSec == null) {
            getLogger().warning("config.yml에 'items' 섹션이 비어 있습니다.");
            return;
        }

        for (String key : itemsSec.getKeys(false)) {
            ConfigurationSection sec = itemsSec.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            String matName = sec.getString("material", "");
            Material mat = Material.matchMaterial(matName);
            if (mat == null || !mat.isItem() || mat.isAir()) {
                getLogger().warning("유효하지 않은 아이템 ID로 건너뜁니다: " + key + " (" + matName + ")");
                continue;
            }

            ShopCategory category = ShopCategory.fromNameOrDefault(sec.getString("category", "BLOCK"), ShopCategory.BLOCK);
            String name = sec.getString("name", mat.name());
            boolean buyOnly = sec.getBoolean("buy-only", false);
            long baseBuy = Math.max(1L, sec.getLong("base-buy", 10L));
            long baseSell = buyOnly ? 0L : Math.max(1L, sec.getLong("base-sell", Math.max(1L, baseBuy / 3)));
            if (!buyOnly && baseSell >= baseBuy) {
                baseBuy = baseSell + 1L;
            }

            long minBuy = Math.max(1L, sec.getLong("min-buy", Math.max(1L, Math.round(baseBuy * 0.5))));
            long maxBuy = Math.max(minBuy, sec.getLong("max-buy", Math.max(baseBuy, Math.round(baseBuy * 1.8))));
            minBuy = Math.min(minBuy, baseBuy);
            maxBuy = Math.max(maxBuy, baseBuy);
            double volatility = clamp(sec.getDouble("volatility", 0.18), 0.0, 0.80);

            ShopItem item = new ShopItem(key, category, mat, name, baseBuy, baseSell, minBuy, maxBuy, volatility, buyOnly);

            ShopItem old = snapshot.get(key);
            String statePath = "item-states." + key;
            if (old != null) {
                item.multiplier = clamp(old.multiplier, item.getMinMultiplier(), item.getMaxMultiplier());
                item.prevMultiplier = Math.max(0.05, old.prevMultiplier);
                item.boughtToday = old.boughtToday;
                item.soldToday = old.soldToday;
                item.boughtYesterday = old.boughtYesterday;
                item.soldYesterday = old.soldYesterday;
                item.lastNewsAffected = old.lastNewsAffected;
                item.history.addAll(old.history);
                trimHistory(item.history);
            } else if (dataConfig.isConfigurationSection(statePath)) {
                item.multiplier = clamp(
                        dataConfig.getDouble(statePath + ".multiplier", 1.0),
                        item.getMinMultiplier(),
                        item.getMaxMultiplier()
                );
                item.prevMultiplier = Math.max(0.05, dataConfig.getDouble(statePath + ".prev-multiplier", item.multiplier));
                item.boughtToday = Math.max(0L, dataConfig.getLong(statePath + ".bought-today", 0L));
                item.soldToday = Math.max(0L, dataConfig.getLong(statePath + ".sold-today", 0L));
                item.boughtYesterday = Math.max(0L, dataConfig.getLong(statePath + ".bought-yesterday", 0L));
                item.soldYesterday = Math.max(0L, dataConfig.getLong(statePath + ".sold-yesterday", 0L));
                item.lastNewsAffected = dataConfig.getBoolean(statePath + ".news-affected", false);
                for (Long h : dataConfig.getLongList(statePath + ".history")) {
                    if (h > 0L) {
                        item.history.add(h);
                    }
                }
                trimHistory(item.history);
            }

            recomputeItemPrices(item, old == null && !dataConfig.isConfigurationSection(statePath));
            if (item.history.isEmpty()) {
                item.history.add(item.currentBuy);
            }

            shopItems.put(key, item);
            itemOrder.add(item);
        }
    }

    private void loadStocks() {
        Map<String, StockEntry> snapshot = new HashMap<>(stocks);
        stocks.clear();
        stockOrder.clear();

        ConfigurationSection listSec = getConfig().getConfigurationSection("stocks.list");
        if (listSec == null) {
            return;
        }

        for (String key : listSec.getKeys(false)) {
            ConfigurationSection sec = listSec.getConfigurationSection(key);
            if (sec == null) {
                continue;
            }
            StockRegion region = StockRegion.fromName(sec.getString("region", "KR"));
            StockTheme theme = StockTheme.fromNameOrDefault(sec.getString("theme", "SEMICONDUCTOR"), StockTheme.SEMICONDUCTOR);
            String name = sec.getString("name", key);
            Material mat = Material.matchMaterial(sec.getString("material", "PAPER"));
            if (mat == null || !mat.isItem() || mat.isAir()) {
                mat = Material.PAPER;
            }

            long minPrice = Math.max(1L, sec.getLong("min-price", 500L));
            long maxPrice = Math.max(minPrice, sec.getLong("max-price", minPrice * 2));
            long basePrice = clampLong(sec.getLong("base-price", minPrice), minPrice, maxPrice);
            double volatility = clamp(sec.getDouble("volatility", 0.15), 0.0, 0.70);

            StockEntry stock = new StockEntry(key, region, theme, name, mat, basePrice, minPrice, maxPrice, volatility);

            StockEntry old = snapshot.get(key);
            String path = "stock-states." + key;
            if (old != null) {
                stock.currentPrice = clampLong(old.currentPrice, minPrice, maxPrice);
                stock.previousPrice = Math.max(1L, old.previousPrice);
                stock.boughtToday = old.boughtToday;
                stock.soldToday = old.soldToday;
                stock.boughtYesterday = old.boughtYesterday;
                stock.soldYesterday = old.soldYesterday;
                stock.lastNewsAffected = old.lastNewsAffected;
                stock.history.addAll(old.history);
                trimHistory(stock.history);
            } else if (dataConfig.isConfigurationSection(path)) {
                stock.currentPrice = clampLong(dataConfig.getLong(path + ".current", basePrice), minPrice, maxPrice);
                stock.previousPrice = Math.max(1L, dataConfig.getLong(path + ".prev", stock.currentPrice));
                stock.boughtToday = Math.max(0L, dataConfig.getLong(path + ".bought-today", 0L));
                stock.soldToday = Math.max(0L, dataConfig.getLong(path + ".sold-today", 0L));
                stock.boughtYesterday = Math.max(0L, dataConfig.getLong(path + ".bought-yesterday", 0L));
                stock.soldYesterday = Math.max(0L, dataConfig.getLong(path + ".sold-yesterday", 0L));
                stock.lastNewsAffected = dataConfig.getBoolean(path + ".news-affected", false);
                for (Long h : dataConfig.getLongList(path + ".history")) {
                    if (h > 0L) {
                        stock.history.add(h);
                    }
                }
                trimHistory(stock.history);
            }

            if (stock.history.isEmpty()) {
                stock.history.add(stock.currentPrice);
            }

            stocks.put(key, stock);
            stockOrder.add(stock);
        }
    }

    private void loadPortfolios() {
        portfolios.clear();
        ConfigurationSection pfSec = dataConfig.getConfigurationSection("portfolios");
        if (pfSec == null) {
            return;
        }
        for (String uuidStr : pfSec.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(uuidStr);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection userSec = pfSec.getConfigurationSection(uuidStr);
            if (userSec == null) {
                continue;
            }
            Map<String, StockHolding> holdings = new HashMap<>();
            for (String stockKey : userSec.getKeys(false)) {
                int shares = Math.max(0, userSec.getInt(stockKey + ".shares", 0));
                double avgPrice = Math.max(0.0, userSec.getDouble(stockKey + ".avg-price", 0.0));
                if (shares > 0) {
                    holdings.put(stockKey, new StockHolding(shares, avgPrice));
                }
            }
            if (!holdings.isEmpty()) {
                portfolios.put(uuid, holdings);
            }
        }
    }

    private void saveIfDirty() {
        if (dataDirty) {
            saveDataNow();
        }
    }

    private void saveDataNow() {
        if (dataConfig == null || dataFile == null) {
            return;
        }

        dataConfig.set("market.last-day", lastProcessedDay);
        dataConfig.set("market.last-rumor-day", lastRumorDay);
        dataConfig.set("market.current-news", currentNewsKey);
        dataConfig.set("market.pending-rumor-news", pendingRumorNewsKey);
        dataConfig.set("market.pending-rumor-accurate", pendingRumorAccurate);
        dataConfig.set("market.pending-rumor-text", pendingRumorText);

        if (!usingVault) {
            dataConfig.set("balances", null);
            for (Map.Entry<UUID, Long> entry : internalBalances.entrySet()) {
                dataConfig.set("balances." + entry.getKey(), entry.getValue());
            }
        }

        dataConfig.set("item-states", null);
        for (ShopItem item : itemOrder) {
            String path = "item-states." + item.key;
            dataConfig.set(path + ".multiplier", item.multiplier);
            dataConfig.set(path + ".prev-multiplier", item.prevMultiplier);
            dataConfig.set(path + ".bought-today", item.boughtToday);
            dataConfig.set(path + ".sold-today", item.soldToday);
            dataConfig.set(path + ".bought-yesterday", item.boughtYesterday);
            dataConfig.set(path + ".sold-yesterday", item.soldYesterday);
            dataConfig.set(path + ".news-affected", item.lastNewsAffected);
            dataConfig.set(path + ".history", new ArrayList<>(item.history));
        }

        dataConfig.set("stock-states", null);
        for (StockEntry stock : stockOrder) {
            String path = "stock-states." + stock.key;
            dataConfig.set(path + ".current", stock.currentPrice);
            dataConfig.set(path + ".prev", stock.previousPrice);
            dataConfig.set(path + ".bought-today", stock.boughtToday);
            dataConfig.set(path + ".sold-today", stock.soldToday);
            dataConfig.set(path + ".bought-yesterday", stock.boughtYesterday);
            dataConfig.set(path + ".sold-yesterday", stock.soldYesterday);
            dataConfig.set(path + ".news-affected", stock.lastNewsAffected);
            dataConfig.set(path + ".history", new ArrayList<>(stock.history));
        }

        dataConfig.set("portfolios", null);
        for (Map.Entry<UUID, Map<String, StockHolding>> entry : portfolios.entrySet()) {
            UUID uuid = entry.getKey();
            for (Map.Entry<String, StockHolding> h : entry.getValue().entrySet()) {
                if (h.getValue().shares > 0) {
                    String path = "portfolios." + uuid + "." + h.getKey();
                    dataConfig.set(path + ".shares", h.getValue().shares);
                    dataConfig.set(path + ".avg-price", h.getValue().avgPrice);
                }
            }
        }

        try {
            dataConfig.save(dataFile);
            dataDirty = false;
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "data.yml 저장 중 오류 발생", e);
        }
    }

    private void saveItemToConfig(ShopItem item) {
        String path = "items." + item.key;
        FileConfiguration cfg = getConfig();
        cfg.set(path + ".category", item.category.name());
        cfg.set(path + ".material", item.material.name());
        cfg.set(path + ".name", item.displayName);
        cfg.set(path + ".base-buy", item.baseBuy);
        cfg.set(path + ".base-sell", item.buyOnly ? 0L : item.baseSell);
        cfg.set(path + ".min-buy", item.minBuy);
        cfg.set(path + ".max-buy", item.maxBuy);
        cfg.set(path + ".volatility", item.volatility);
        cfg.set(path + ".buy-only", item.buyOnly);
        saveConfig();
    }

    private void saveStockToConfig(StockEntry stock) {
        String path = "stocks.list." + stock.key;
        FileConfiguration cfg = getConfig();
        cfg.set(path + ".region", stock.region.name());
        cfg.set(path + ".theme", stock.theme.name());
        cfg.set(path + ".name", stock.displayName);
        cfg.set(path + ".material", stock.icon.name());
        cfg.set(path + ".base-price", stock.basePrice);
        cfg.set(path + ".min-price", stock.minPrice);
        cfg.set(path + ".max-price", stock.maxPrice);
        cfg.set(path + ".volatility", stock.volatility);
        saveConfig();
    }

    private void recomputeItemPrices(ShopItem item, boolean resetPrev) {
        long buy = Math.max(1L, Math.round(item.baseBuy * item.multiplier));
        long sell = item.buyOnly ? 0L : Math.max(1L, Math.round(item.baseSell * item.multiplier));
        if (!item.buyOnly && sell >= buy) {
            buy = sell + 1L;
        }
        if (resetPrev) {
            item.previousBuy = buy;
            item.previousSell = sell;
        } else {
            item.previousBuy = Math.max(1L, Math.round(item.baseBuy * item.prevMultiplier));
            item.previousSell = item.buyOnly ? 0L : Math.max(1L, Math.round(item.baseSell * item.prevMultiplier));
            if (!item.buyOnly && item.previousSell >= item.previousBuy) {
                item.previousBuy = item.previousSell + 1L;
            }
        }
        item.currentBuy = buy;
        item.currentSell = sell;
    }

    // =========================================================================
    // 마인크래프트 시간 감지 (06:00 개장 / 20:00 찌라시) 및 시세 변동 엔진
    // =========================================================================

    private World getReferenceWorld() {
        World world = Bukkit.getWorld(targetWorldName);
        if (world != null) {
            return world;
        }
        for (World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                return w;
            }
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    private void syncInitialDay() {
        World world = getReferenceWorld();
        if (world == null) {
            return;
        }
        long currentDay = Math.floorDiv(world.getFullTime(), TICKS_PER_DAY);
        if (lastProcessedDay < 0L) {
            lastProcessedDay = currentDay;
            dataDirty = true;
            saveDataNow();
        }
    }

    private void checkMinecraftClockEvents() {
        World world = getReferenceWorld();
        if (world == null) {
            return;
        }

        long fullTime = world.getFullTime();
        long currentDay = Math.floorDiv(fullTime, TICKS_PER_DAY);
        long timeOfDay = Math.floorMod(fullTime, TICKS_PER_DAY);

        if (lastProcessedDay < 0L) {
            lastProcessedDay = currentDay;
            dataDirty = true;
            return;
        }

        // 아침 06:00 도달 (침대 수면 스킵 포함)
        if (currentDay > lastProcessedDay) {
            lastProcessedDay = currentDay;
            updateMarketPrices(false);
            return;
        }
        if (currentDay < lastProcessedDay) {
            lastProcessedDay = currentDay;
            lastRumorDay = currentDay - 1L;
            dataDirty = true;
            return;
        }

        // 저녁 20:00 예고 찌라시 발동
        if (rumorEnabled && currentDay > lastRumorDay
                && timeOfDay >= EVENING_RUMOR_TICK && timeOfDay < 22_000L
                && !newsPool.isEmpty() && !Bukkit.getOnlinePlayers().isEmpty()) {
            lastRumorDay = currentDay;
            triggerEveningRumor();
        }
    }

    private void triggerEveningRumor() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        if (random.nextDouble() >= rumorChance) {
            pendingRumorNewsKey = "";
            pendingRumorText = "";
            pendingRumorAccurate = false;
            dataDirty = true;
            return;
        }

        NewsEvent picked = pickRandomNews(random);
        if (picked == null) {
            return;
        }

        pendingRumorNewsKey = picked.key;
        pendingRumorAccurate = random.nextDouble() < rumorAccuracy;
        pendingRumorText = picked.rumor;
        dataDirty = true;

        Component msg = Component.text("[저녁 찌라시] ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                .append(Component.text(picked.rumor, NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false));
        Component closeNote = lockBuyAfterRumor
                ? Component.text("[주식 장 마감] ", NamedTextColor.RED, TextDecoration.BOLD)
                        .append(Component.text("20:00~06:00 장 마감 구간에는 신규 주식 매수가 제한됩니다. (매도는 가능)", NamedTextColor.YELLOW)
                                .decoration(TextDecoration.BOLD, false))
                : null;
        Component actionBar = Component.text("소문: " + picked.title + " 조짐?", NamedTextColor.LIGHT_PURPLE);

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.sendMessage(msg);
            if (closeNote != null) p.sendMessage(closeNote);
            p.sendActionBar(actionBar);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.45f, 0.9f);
        }
    }

    /**
     * 현재 주식 신규 매수가 제한된 구간인지 판별합니다. (매도는 항상 허용)
     * @return 제한 사유 문자열, 매수 가능하면 null
     */
    private String getStockBuyLockReason() {
        World world = getReferenceWorld();
        long timeOfDay = (world != null) ? Math.floorMod(world.getFullTime(), TICKS_PER_DAY) : 0L;
        boolean hasActiveNews = getCurrentNews() != null;

        if (lockBuyAfterRumor && timeOfDay >= EVENING_RUMOR_TICK) {
            return "장 마감(20:00~06:00) 구간에는 신규 매수가 제한됩니다! (매도는 가능)";
        }
        if (lockBuyEntireNewsDay && hasActiveNews) {
            return "오늘은 시장 뉴스 발동일로 신규 매수가 제한됩니다! (매도는 가능)";
        }
        if (lockBuyAfterNewsTicks > 0L && hasActiveNews && timeOfDay < lockBuyAfterNewsTicks) {
            long secLeft = Math.max(1L, Math.round((lockBuyAfterNewsTicks - timeOfDay) / 20.0));
            return "속보 직후 서킷브레이커 발동 중! (약 " + secLeft + "초 후 매수 재개, 매도는 가능)";
        }
        return null;
    }

    public void updateMarketPrices(boolean manual) {
        ThreadLocalRandom random = ThreadLocalRandom.current();

        // 1. 오늘의 뉴스 선택 (전날 찌라시가 적중하면 해당 뉴스 발동)
        NewsEvent activeNews = resolveMorningNews(random);
        currentNewsKey = (activeNews != null) ? activeNews.key : "CALM";
        pendingRumorNewsKey = "";
        pendingRumorText = "";
        pendingRumorAccurate = false;

        // 2. 상점 품목 시세 갱신 (개별 변동 + 전날 수요·공급 압력 + 뉴스 + 평균 회귀)
        for (ShopItem item : itemOrder) {
            item.prevMultiplier = item.multiplier;
            item.previousBuy = item.currentBuy;
            item.previousSell = item.currentSell;

            long netVol = item.boughtToday - item.soldToday;
            double demandPressure = Math.tanh(netVol / shopVolumeSensitivity) * supplyDemandMaxImpact;
            double randomMove = randomDouble(random, -item.volatility, item.volatility);
            double reversion = -(item.multiplier - 1.0) * meanReversionStrength;
            double newsBonus = (activeNews != null) ? activeNews.getItemBonus(item) : 0.0;
            item.lastNewsAffected = Math.abs(newsBonus) > 0.0001;

            double delta = clamp(randomMove + demandPressure + newsBonus + reversion, -0.55, 0.70);
            item.multiplier = clamp(item.multiplier * (1.0 + delta), item.getMinMultiplier(), item.getMaxMultiplier());
            recomputeItemPrices(item, false);

            item.history.add(item.currentBuy);
            trimHistory(item.history);

            item.boughtYesterday = item.boughtToday;
            item.soldYesterday = item.soldToday;
            item.boughtToday = 0L;
            item.soldToday = 0L;
        }

        // 3. 한·미 대장주 시세 갱신 (동일 공식 연동!)
        for (StockEntry stock : stockOrder) {
            stock.previousPrice = stock.currentPrice;

            long netVol = stock.boughtToday - stock.soldToday;
            double demandPressure = Math.tanh(netVol / stockVolumeSensitivity) * supplyDemandMaxImpact;
            double randomMove = randomDouble(random, -stock.volatility, stock.volatility);
            double deviation = (stock.currentPrice - stock.basePrice) / (double) Math.max(1L, stock.basePrice);
            double reversion = -deviation * meanReversionStrength;
            double newsBonus = (activeNews != null) ? activeNews.getStockBonus(stock) : 0.0;
            stock.lastNewsAffected = Math.abs(newsBonus) > 0.0001;

            double delta = clamp(randomMove + demandPressure + newsBonus + reversion, -0.45, 0.55);
            long computed = Math.round(stock.currentPrice * (1.0 + delta));
            if (computed == stock.currentPrice && stock.volatility > 0.0 && Math.abs(delta) >= 0.02) {
                computed += (delta > 0.0) ? 1L : -1L;
            }
            stock.currentPrice = clampLong(computed, stock.minPrice, stock.maxPrice);

            stock.history.add(stock.currentPrice);
            trimHistory(stock.history);

            stock.boughtYesterday = stock.boughtToday;
            stock.soldYesterday = stock.soldToday;
            stock.boughtToday = 0L;
            stock.soldToday = 0L;
        }

        dataDirty = true;
        saveDataNow();

        // 4. 열어 둔 상점/주식 GUI 실시간 새로고침
        for (Player online : Bukkit.getOnlinePlayers()) {
            InventoryHolder topHolder = online.getOpenInventory().getTopInventory().getHolder();
            if (topHolder instanceof ShopGuiHolder holder) {
                renderGui(holder, online);
                online.playSound(online.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.65f, 1.25f);
            }
        }

        // 5. 개장 벨 + 타이틀 + 속보 카드 공지
        if (broadcastUpdate || manual) {
            broadcastOpeningNews(activeNews, manual);
        }
    }

    private NewsEvent resolveMorningNews(ThreadLocalRandom random) {
        if (newsPool.isEmpty()) {
            return null;
        }
        if (!pendingRumorNewsKey.isEmpty() && newsPool.containsKey(pendingRumorNewsKey)) {
            if (pendingRumorAccurate) {
                return newsPool.get(pendingRumorNewsKey);
            }
            // 찌라시가 빗나간 경우: 다른 뉴스 또는 평온 장세
            if (random.nextDouble() < 0.5) {
                return null;
            }
            List<NewsEvent> candidates = new ArrayList<>();
            for (NewsEvent ev : newsPool.values()) {
                if (!ev.key.equals(pendingRumorNewsKey) && isNewsEligibleForCurrentSeason(ev)) {
                    candidates.add(ev);
                }
            }
            return candidates.isEmpty() ? null : pickWeightedNews(candidates, random);
        }

        if (random.nextDouble() < newsChance) {
            return pickRandomNews(random);
        }
        return null;
    }

    private String getCurrentSeasonName() {
        World world = getReferenceWorld();
        if (world == null || serverLifeSeasonKey == null) return null;
        String raw = world.getPersistentDataContainer().get(serverLifeSeasonKey, PersistentDataType.STRING);
        return (raw != null && !raw.isBlank()) ? raw.toUpperCase(Locale.ROOT) : null;
    }

    private String formatKoreanSeason(String season) {
        if (season == null) return null;
        return switch (season) {
            case "SPRING" -> "봄";
            case "SUMMER" -> "여름";
            case "AUTUMN" -> "가을";
            case "WINTER" -> "겨울";
            default -> null;
        };
    }

    private boolean isNewsEligibleForCurrentSeason(NewsEvent ev) {
        if (ev.seasons.isEmpty()) return true;
        String cur = getCurrentSeasonName();
        return cur == null || ev.seasons.contains(cur);
    }

    private NewsEvent pickRandomNews(ThreadLocalRandom random) {
        if (newsPool.isEmpty()) {
            return null;
        }
        List<NewsEvent> eligible = new ArrayList<>();
        for (NewsEvent ev : newsPool.values()) {
            if (isNewsEligibleForCurrentSeason(ev)) {
                eligible.add(ev);
            }
        }
        if (eligible.isEmpty()) {
            eligible.addAll(newsPool.values());
        }
        return pickWeightedNews(eligible, random);
    }

    private NewsEvent pickWeightedNews(List<NewsEvent> list, ThreadLocalRandom random) {
        String cur = getCurrentSeasonName();
        double totalWeight = 0.0;
        double[] weights = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            NewsEvent ev = list.get(i);
            // 현재 계절 맞춤 뉴스는 3.5배 높은 가중치로 등장!
            double w = (cur != null && !ev.seasons.isEmpty() && ev.seasons.contains(cur)) ? 3.5 : 1.0;
            weights[i] = w;
            totalWeight += w;
        }
        double roll = random.nextDouble() * totalWeight;
        double acc = 0.0;
        for (int i = 0; i < list.size(); i++) {
            acc += weights[i];
            if (roll <= acc) return list.get(i);
        }
        return list.getLast();
    }

    private void broadcastOpeningNews(NewsEvent activeNews, boolean manual) {
        String tag = manual ? "수동 개장" : "06:00 개장!";
        String subTitle = (activeNews != null) ? activeNews.title : "평온한 장세";
        NamedTextColor titleColor = (activeNews != null) ? NamedTextColor.GOLD : NamedTextColor.AQUA;

        Title title = Title.title(
                Component.text(tag, titleColor, TextDecoration.BOLD),
                Component.text(subTitle, NamedTextColor.WHITE),
                Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(700))
        );

        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.7f, 1.15f);
        }

        List<ShopItem> gainers = getTopMovers(true, 1);
        List<ShopItem> losers = getTopMovers(false, 1);

        Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        Bukkit.broadcast(Component.text("[" + (manual ? "시장 수동 갱신" : "아침 시장 속보") + "] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(
                        activeNews != null ? activeNews.headline : "오늘은 큰 뉴스 없이 개별 시세와 수급에 따라 움직입니다.",
                        NamedTextColor.WHITE
                ).decoration(TextDecoration.BOLD, false)));

        if (!gainers.isEmpty() && !losers.isEmpty()) {
            ShopItem topUp = gainers.getFirst();
            ShopItem topDown = losers.getFirst();
            Bukkit.broadcast(Component.text("  상점 급등: ", NamedTextColor.GRAY)
                    .append(Component.text(topUp.displayName + " " + formatPercent(topUp.getChangePercent()), topUp.getChangeColor()))
                    .append(Component.text("   |   ", NamedTextColor.DARK_GRAY))
                    .append(Component.text("상점 급락: ", NamedTextColor.GRAY))
                    .append(Component.text(topDown.displayName + " " + formatPercent(topDown.getChangePercent()), topDown.getChangeColor())));
        }

        if (stocksEnabled && !stockOrder.isEmpty()) {
            StockEntry topStk = stockOrder.stream().max(Comparator.comparingDouble(StockEntry::getChangePercent)).orElse(null);
            StockEntry botStk = stockOrder.stream().min(Comparator.comparingDouble(StockEntry::getChangePercent)).orElse(null);
            if (topStk != null && botStk != null) {
                Bukkit.broadcast(Component.text("  증시 강세: ", NamedTextColor.GRAY)
                        .append(Component.text(topStk.displayName + " " + formatPercent(topStk.getChangePercent()), topStk.getChangeColor()))
                        .append(Component.text("   |   ", NamedTextColor.DARK_GRAY))
                        .append(Component.text("증시 약세: ", NamedTextColor.GRAY))
                        .append(Component.text(botStk.displayName + " " + formatPercent(botStk.getChangePercent()), botStk.getChangeColor())));
            }
        }
        Bukkit.broadcast(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
    }

    private List<ShopItem> getTopMovers(boolean gainers, int limit) {
        Comparator<ShopItem> cmp = Comparator.comparingDouble(ShopItem::getChangePercent);
        if (gainers) {
            cmp = cmp.reversed();
        }
        return itemOrder.stream()
                .sorted(cmp)
                .limit(limit)
                .toList();
    }

    private NewsEvent getCurrentNews() {
        return newsPool.get(currentNewsKey);
    }

    private void trimHistory(List<Long> history) {
        while (history.size() > historyLength) {
            history.removeFirst();
        }
    }

    // =========================================================================
    // 상점 주인 NPC 소환 · 제거 · 보호 이벤트
    // =========================================================================

    private Villager.Profession resolveProfession(String raw) {
        if (raw == null) {
            return Villager.Profession.FARMER;
        }
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "CARTOGRAPHER" -> Villager.Profession.CARTOGRAPHER;
            case "LIBRARIAN" -> Villager.Profession.LIBRARIAN;
            case "CLERIC" -> Villager.Profession.CLERIC;
            case "MASON" -> Villager.Profession.MASON;
            case "TOOLSMITH" -> Villager.Profession.TOOLSMITH;
            case "ARMORER" -> Villager.Profession.ARMORER;
            case "WEAPONSMITH" -> Villager.Profession.WEAPONSMITH;
            case "FISHERMAN" -> Villager.Profession.FISHERMAN;
            case "BUTCHER" -> Villager.Profession.BUTCHER;
            case "SHEPHERD" -> Villager.Profession.SHEPHERD;
            case "FLETCHER" -> Villager.Profession.FLETCHER;
            case "LEATHERWORKER" -> Villager.Profession.LEATHERWORKER;
            default -> Villager.Profession.FARMER;
        };
    }

    private ItemStack dyedLeather(Material mat, int r, int g, int b) {
        ItemStack stack = new ItemStack(mat);
        if (stack.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(Color.fromRGB(r, g, b));
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ResolvableProfile buildNpcProfile() {
        if (npcSkinTexture != null && !npcSkinTexture.isBlank()) {
            ResolvableProfile.Builder b = ResolvableProfile.resolvableProfile();
            if (npcSkinName != null && !npcSkinName.isBlank()) b.name(npcSkinName);
            b.addProperty(new ProfileProperty("textures", npcSkinTexture,
                    (npcSkinSignature != null && !npcSkinSignature.isBlank()) ? npcSkinSignature : null));
            return b.build();
        }
        if (npcSkinName != null && !npcSkinName.isBlank()) {
            return ResolvableProfile.resolvableProfile().name(npcSkinName).build();
        }
        return ResolvableProfile.resolvableProfile()
                .skinPatch(patch -> patch
                        .body(Key.key("customforge", "entity/merchant_npc"))
                        .model(PlayerTextures.SkinModel.CLASSIC))
                .build();
    }

    private void spawnShopNpc(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            player.sendMessage(errorMsg("현재 월드 정보를 찾을 수 없습니다."));
            return;
        }

        world.spawn(loc, Mannequin.class, m -> {
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setPersistent(true);
            m.setRemoveWhenFarAway(false);
            m.setMainHand(MainHand.RIGHT);
            m.customName(plainBold(npcDisplayName, NamedTextColor.GOLD));
            m.setCustomNameVisible(true);
            m.setDescription(plain(npcSubtitle, NamedTextColor.YELLOW));

            ResolvableProfile profile = buildNpcProfile();
            if (profile != null) m.setProfile(profile);

            EntityEquipment eq = m.getEquipment();
            if (eq != null) {
                eq.setItemInMainHand(new ItemStack(Material.EMERALD));
                eq.setItemInOffHand(new ItemStack(Material.WRITABLE_BOOK));
            }
            m.getPersistentDataContainer().set(npcTagKey, PersistentDataType.BYTE, (byte) 1);
        });

        player.playSound(loc, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.25f);
        player.sendMessage(Component.text("[상점 NPC] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text("마네킹 상점 주인 NPC를 소환했습니다! (제거: 바라보고 /상점npc 제거)", NamedTextColor.GREEN)
                        .decoration(TextDecoration.BOLD, false)));
    }

    private void removeLookedShopNpc(Player player) {
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();

        Entity bestTarget = null;
        double bestScore = -1.0;

        for (Entity entity : player.getNearbyEntities(6.0, 6.0, 6.0)) {
            if (!(entity instanceof Mannequin || entity instanceof Villager) || !isShopNpc(entity)) {
                continue;
            }
            Vector toEntity = entity.getLocation().add(0.0, 1.0, 0.0).toVector().subtract(eye.toVector());
            double distance = toEntity.length();
            if (distance > 6.5) {
                continue;
            }
            double dot = toEntity.normalize().dot(direction);
            if (dot > 0.78) {
                double score = dot - (distance * 0.03);
                if (score > bestScore) {
                    bestScore = score;
                    bestTarget = entity;
                }
            }
        }

        if (bestTarget == null) {
            player.sendMessage(errorMsg("6칸 이내에서 바라보는 상점 주인 NPC를 찾지 못했습니다."));
            return;
        }

        removeNpcLabels(bestTarget);
        bestTarget.remove();
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.6f, 1.0f);
        player.sendMessage(Component.text("[상점 NPC] ", NamedTextColor.GOLD)
                .append(Component.text("상점 주인 NPC를 제거했습니다.", NamedTextColor.YELLOW)));
    }

    private void removeNpcLabels(Entity villager) {
        String ownerId = villager.getUniqueId().toString();
        for (Entity nearby : villager.getNearbyEntities(3.0, 5.0, 3.0)) {
            if (nearby instanceof TextDisplay display) {
                String tag = display.getPersistentDataContainer().get(npcLabelOwnerKey, PersistentDataType.STRING);
                if (ownerId.equals(tag)) {
                    display.remove();
                }
            }
        }
    }

    private boolean isShopNpc(Entity entity) {
        if (entity == null) {
            return false;
        }
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        Byte marker = pdc.get(npcTagKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (!isShopNpc(event.getRightClicked())) {
            return;
        }
        event.setCancelled(true);
        // 왼손 중복 호출 방지
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        openMainHub(player);
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_TRADE, 0.7f, 1.05f);
    }

    @EventHandler
    public void onNpcDamage(EntityDamageEvent event) {
        if (isShopNpc(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onNpcCombust(EntityCombustEvent event) {
        if (isShopNpc(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onNpcTransform(EntityTransformEvent event) {
        if (isShopNpc(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onNpcCareerChange(VillagerCareerChangeEvent event) {
        if (isShopNpc(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onNpcVehicleEnter(VehicleEnterEvent event) {
        if (isShopNpc(event.getEntered())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onNpcDeath(EntityDeathEvent event) {
        if (isShopNpc(event.getEntity())) {
            removeNpcLabels(event.getEntity());
        }
    }

    // =========================================================================
    // GUI 열기 / 렌더링 엔진 (메인 허브 · 카테고리 · 한·미 주식 · OP 편집기)
    // =========================================================================

    private void openMainHub(Player player) {
        ShopGuiHolder holder = new ShopGuiHolder(GuiType.MAIN_HUB, null, null, 0);
        Inventory inv = Bukkit.createInventory(holder, 54, plainBold("✦ StockShop 거래소 허브 ✦", NamedTextColor.GOLD));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openCategoryGui(Player player, ShopCategory category, int page) {
        List<ShopItem> list = getItemsByCategory(category);
        int perPage = CATEGORY_SHOWCASE_SLOTS.length;
        int maxPage = Math.max(0, (list.size() - 1) / perPage);
        int safePage = (int) clampLong(page, 0L, maxPage);

        ShopGuiHolder holder = new ShopGuiHolder(GuiType.CATEGORY, category, null, safePage);
        Component title = plainBold("✦ " + category.label + " 시세 상점", category.color)
                .append(Component.text(" (" + (safePage + 1) + "/" + (maxPage + 1) + ")", NamedTextColor.GRAY)
                        .decoration(TextDecoration.BOLD, false));
        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openStockGui(Player player) {
        if (!stocksEnabled) {
            player.sendMessage(errorMsg("현재 주식 시장이 비활성화되어 있습니다."));
            return;
        }
        ShopGuiHolder holder = new ShopGuiHolder(GuiType.STOCKS, null, null, 0);
        Inventory inv = Bukkit.createInventory(holder, 54, plainBold("✦ 한·미 테마 주식 거래소 ✦", NamedTextColor.AQUA));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openEditHub(Player player, ShopCategory selectedCategory, boolean viewingStocks, int page) {
        GuiType type = viewingStocks ? GuiType.EDIT_STOCK_LIST : GuiType.EDIT_ITEM_LIST;
        ShopGuiHolder holder = new ShopGuiHolder(type, selectedCategory, null, Math.max(0, page));
        String titleStr = viewingStocks ? "상점편집 · 주식 종목" : ("상점편집 · " + selectedCategory.label);
        Inventory inv = Bukkit.createInventory(holder, 54, plainBold(titleStr, NamedTextColor.DARK_RED));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openEditItemDetail(Player player, ShopItem item) {
        ShopGuiHolder holder = new ShopGuiHolder(GuiType.EDIT_ITEM_DETAIL, item.category, item.key, 0);
        Inventory inv = Bukkit.createInventory(holder, 27, plainBold("품목 편집 · " + item.displayName, NamedTextColor.DARK_RED));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void openEditStockDetail(Player player, StockEntry stock) {
        ShopGuiHolder holder = new ShopGuiHolder(GuiType.EDIT_STOCK_DETAIL, null, stock.key, 0);
        Inventory inv = Bukkit.createInventory(holder, 27, plainBold("주식 편집 · " + stock.displayName, NamedTextColor.DARK_RED));
        holder.setInventory(inv);
        renderGui(holder, player);
        player.openInventory(inv);
    }

    private void renderGui(ShopGuiHolder holder, Player player) {
        switch (holder.type) {
            case MAIN_HUB -> renderMainHub(holder, player);
            case CATEGORY -> renderCategoryGui(holder, player);
            case STOCKS -> renderStockGui(holder, player);
            case EDIT_ITEM_LIST -> renderEditItemList(holder);
            case EDIT_STOCK_LIST -> renderEditStockList(holder);
            case EDIT_ITEM_DETAIL -> renderEditItemDetail(holder);
            case EDIT_STOCK_DETAIL -> renderEditStockDetail(holder);
        }
    }

    private void renderMainHub(ShopGuiHolder holder, Player player) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);
        fillRow(inv, 0, Material.BLACK_STAINED_GLASS_PANE);
        fillRow(inv, 3, Material.BLACK_STAINED_GLASS_PANE);
        fillRow(inv, 5, Material.BLACK_STAINED_GLASS_PANE);

        // 상단 골드 액자 + 오늘의 시장 속보 & 거래 상태 배너
        ItemStack goldPane = simpleIcon(Material.YELLOW_STAINED_GLASS_PANE, Component.text(" "), List.of());
        ItemStack cyanPane = simpleIcon(Material.CYAN_STAINED_GLASS_PANE, Component.text(" "), List.of());
        inv.setItem(0, goldPane);
        inv.setItem(8, goldPane);
        inv.setItem(3, goldPane);
        inv.setItem(5, goldPane);
        inv.setItem(4, buildNewsIcon());

        // 좌측 실물 상점 5대 카테고리 (10, 11, 12, 19, 20) + 좌우 프레임
        inv.setItem(9, cyanPane);
        inv.setItem(18, cyanPane);
        inv.setItem(10, buildCategoryButton(ShopCategory.FARM));
        inv.setItem(11, buildCategoryButton(ShopCategory.LIVESTOCK));
        inv.setItem(12, buildCategoryButton(ShopCategory.MINERAL));
        inv.setItem(19, buildCategoryButton(ShopCategory.LOOT));
        inv.setItem(20, buildCategoryButton(ShopCategory.BLOCK));
        inv.setItem(21, simpleIcon(
                Material.SPYGLASS,
                plainBold("생활 경제 가이드", NamedTextColor.AQUA),
                List.of(
                        plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY),
                        plain("• 농사: ", NamedTextColor.GREEN).append(plain("저점 보장 · 안정 수익형", NamedTextColor.WHITE)),
                        plain("• 축산: ", NamedTextColor.YELLOW).append(plain("목장 교환소 시너지 부업형", NamedTextColor.WHITE)),
                        plain("• 광물/사냥: ", NamedTextColor.AQUA).append(plain("균형 성장 · 탐험 보상형", NamedTextColor.WHITE)),
                        plain("• 낚시: ", NamedTextColor.LIGHT_PURPLE).append(plain("저점 낮음 · 대물 한 방 로또형", NamedTextColor.WHITE)),
                        plain("• 주식: ", NamedTextColor.GOLD).append(plain("뉴스/장마감 전략 투자형", NamedTextColor.WHITE))
                )
        ));

        // 중앙 세로 디바이더 (실물 상점 ↔ 증시·특가 구역)
        inv.setItem(13, goldPane);
        inv.setItem(22, goldPane);
        inv.setItem(17, goldPane);
        inv.setItem(26, goldPane);

        // 우측 증시 & 스포트라이트 구역
        inv.setItem(14, buildTopMoversIcon(true));
        if (stocksEnabled) {
            String lockReason = getStockBuyLockReason();
            List<Component> stkLore = new ArrayList<>();
            stkLore.add(plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
            stkLore.add(plain("한국 대장주 5종 + 미국 대장주 5종", NamedTextColor.WHITE));
            stkLore.add(plain("28종 글로벌 뉴스와 실시간 연동됩니다!", NamedTextColor.AQUA));
            stkLore.add(Component.empty());
            stkLore.add(plain("장 상태: ", NamedTextColor.GRAY).append(
                    lockReason == null
                            ? plainBold("● 정규장 거래 가능", NamedTextColor.GREEN)
                            : plainBold("● 매수 제한 (매도 가능)", NamedTextColor.RED)
            ));
            stkLore.add(plain("보유 평가액: ", NamedTextColor.GRAY)
                    .append(plain(formatMoney(calculatePortfolioValue(player.getUniqueId())), NamedTextColor.YELLOW)));
            stkLore.add(Component.empty());
            stkLore.add(plain("▶ 클릭하여 주식 거래소 입장", NamedTextColor.GREEN));
            ItemStack stkBtn = simpleIcon(Material.NETHER_STAR, plainBold("★ 한·미 테마 주식 거래소 ★", NamedTextColor.GOLD), stkLore);
            applyGlint(stkBtn);
            inv.setItem(15, stkBtn);
        }
        inv.setItem(16, buildTopMoversIcon(false));

        ItemStack amberGlow = simpleIcon(Material.ORANGE_STAINED_GLASS_PANE, Component.text(" "), List.of());
        inv.setItem(23, amberGlow);
        inv.setItem(25, amberGlow);
        ShopItem elytra = shopItems.get("elytra");
        if (elytra != null) {
            inv.setItem(24, buildElytraSpotlightIcon(elytra));
        } else {
            inv.setItem(24, buildCategoryButton(ShopCategory.SPECIAL));
        }

        // 5행: 내 지갑 · 포트폴리오 · 시장 시계
        inv.setItem(38, buildWalletIcon(player, "좌클릭: 구매 | 우클릭: 판매"));
        inv.setItem(40, buildPortfolioIcon(player));
        inv.setItem(42, buildClockIcon());

        // 6행: 닫기
        inv.setItem(45, goldPane);
        inv.setItem(53, goldPane);
        inv.setItem(49, simpleIcon(Material.BARRIER, plainBold("상점 닫기", NamedTextColor.RED), List.of()));
    }

    private void renderCategoryGui(ShopGuiHolder holder, Player player) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.BLACK_STAINED_GLASS_PANE);

        // 상단 1행: 카테고리 즉시 전환 탭 (1~5) + 속보 미니카드 (7)
        for (int i = 0; i < MAIN_CATEGORIES.length; i++) {
            ShopCategory c = MAIN_CATEGORIES[i];
            boolean selected = (c == holder.category);
            ItemStack tab = simpleIcon(
                    c.icon,
                    plainBold((selected ? "✦ " : "") + c.label + (selected ? " (현재)" : ""),
                            selected ? NamedTextColor.GREEN : c.color),
                    List.of(
                            plain(c.description, NamedTextColor.GRAY),
                            selected ? plain("현재 보고 있는 카테고리입니다.", NamedTextColor.GREEN)
                                    : plain("▶ 클릭하여 바로 이동", NamedTextColor.YELLOW)
                    )
            );
            if (selected) applyGlint(tab);
            inv.setItem(1 + i, tab);
        }
        inv.setItem(7, buildNewsIcon());

        // 좌우 카테고리 테마 컬러 액자 테두리
        Material accentPane = categoryAccentPane(holder.category);
        ItemStack frame = simpleIcon(accentPane, Component.text(" "), List.of());
        for (int r = 1; r <= 3; r++) {
            inv.setItem(r * 9, frame);
            inv.setItem(r * 9 + 8, frame);
        }
        fillRow(inv, 4, Material.GRAY_STAINED_GLASS_PANE);

        // 중앙 7×3 = 21칸 깔끔한 진열대
        List<ShopItem> list = getItemsByCategory(holder.category);
        int perPage = CATEGORY_SHOWCASE_SLOTS.length;
        int maxPage = Math.max(0, (list.size() - 1) / perPage);
        int safePage = (int) clampLong(holder.page, 0L, maxPage);
        holder.page = safePage;

        ItemStack emptySlot = simpleIcon(Material.LIGHT_GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int s : CATEGORY_SHOWCASE_SLOTS) {
            inv.setItem(s, emptySlot);
        }

        int start = safePage * perPage;
        int end = Math.min(list.size(), start + perPage);
        for (int i = start; i < end; i++) {
            inv.setItem(CATEGORY_SHOWCASE_SLOTS[i - start], buildShopItemIcon(list.get(i), player));
        }

        // 하단 6행: 네비게이션 & 일괄 판매 컨트롤 바
        fillRow(inv, 5, Material.BLACK_STAINED_GLASS_PANE);
        if (safePage > 0) {
            inv.setItem(45, simpleIcon(Material.ARROW, plainBold("◀ 이전 페이지", NamedTextColor.YELLOW), List.of()));
        }
        inv.setItem(47, simpleIcon(Material.OAK_DOOR, plainBold("◀ 메인 허브로", NamedTextColor.YELLOW), List.of()));
        inv.setItem(49, buildWalletIcon(player, "좌: 1개 / Shift+좌: 1묶음 | 우: 1개 / Shift+우: 전량"));
        inv.setItem(50, buildClockIcon());
        inv.setItem(51, buildCategorySellAllIcon(holder.category, player));
        if (safePage < maxPage) {
            inv.setItem(53, simpleIcon(Material.ARROW, plainBold("다음 페이지 ▶", NamedTextColor.YELLOW), List.of()));
        }
    }

    private void renderStockGui(ShopGuiHolder holder, Player player) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);
        fillRow(inv, 0, Material.BLACK_STAINED_GLASS_PANE);
        fillRow(inv, 2, Material.BLACK_STAINED_GLASS_PANE);
        fillRow(inv, 5, Material.BLACK_STAINED_GLASS_PANE);

        ItemStack goldPane = simpleIcon(Material.YELLOW_STAINED_GLASS_PANE, Component.text(" "), List.of());
        inv.setItem(0, goldPane);
        inv.setItem(8, goldPane);
        inv.setItem(46, goldPane);
        inv.setItem(52, goldPane);

        // 상단 1행: 거래 상태 배지(2) · 오늘의 시장 속보(4) · 거래 규칙/한도(6)
        String lockReason = getStockBuyLockReason();
        inv.setItem(2, simpleIcon(
                lockReason == null ? Material.LIME_DYE : Material.RED_DYE,
                plainBold(lockReason == null ? "● 정규장 거래 중 (매수/매도 가능)" : "● 신규 매수 제한 중 (매도 가능)",
                        lockReason == null ? NamedTextColor.GREEN : NamedTextColor.RED),
                lockReason == null
                        ? List.of(
                                plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY),
                                plain("현재 자유롭게 주식을 매수·매도할 수 있습니다.", NamedTextColor.WHITE),
                                plain("※ 20:00~06:00 장 마감 및 속보 직후에는 매수 제한", NamedTextColor.DARK_GRAY)
                        )
                        : List.of(
                                plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY),
                                plain(lockReason, NamedTextColor.YELLOW),
                                plain("보유 주식 매도는 언제든 가능합니다!", NamedTextColor.AQUA)
                        )
        ));
        inv.setItem(4, buildNewsIcon());
        inv.setItem(6, simpleIcon(
                Material.WRITABLE_BOOK,
                plainBold("거래소 규정 & 수수료", NamedTextColor.AQUA),
                List.of(
                        plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY),
                        plain("종목당 최대 보유: ", NamedTextColor.GRAY)
                                .append(plain(maxSharesPerStock > 0 ? maxSharesPerStock + "주" : "무제한", NamedTextColor.YELLOW)),
                        plain("매도 거래세: ", NamedTextColor.GRAY)
                                .append(plain(formatFeePercent(stockSellFeeRate), NamedTextColor.GOLD)),
                        plain("장 마감(20:00~06:00): ", NamedTextColor.GRAY)
                                .append(plain(lockBuyAfterRumor ? "신규 매수 금지" : "자유 거래", NamedTextColor.RED)),
                        plain("뉴스 직후 서킷브레이커: ", NamedTextColor.GRAY)
                                .append(plain(lockBuyAfterNewsTicks > 0 ? Math.round(lockBuyAfterNewsTicks / 20.0) + "초 매수 정지" : "미사용", NamedTextColor.LIGHT_PURPLE))
                )
        ));

        // 2행: 한국 5종 (10 배너, 11~15 종목, 16 KR 지수 요약)
        ItemStack redPane = simpleIcon(Material.RED_STAINED_GLASS_PANE, Component.text(" "), List.of());
        inv.setItem(9, redPane);
        inv.setItem(17, redPane);
        inv.setItem(10, simpleIcon(
                Material.RED_BANNER,
                plainBold("KR · 한국 테마 대장주", NamedTextColor.RED),
                List.of(plain("반도체 · 모빌리티 · 방산 · 바이오 · 금융", NamedTextColor.GRAY))
        ));
        List<StockEntry> krList = stockOrder.stream().filter(s -> s.region == StockRegion.KR).limit(5).toList();
        for (int i = 0; i < krList.size(); i++) {
            inv.setItem(11 + i, buildStockIcon(krList.get(i), player, lockReason));
        }
        inv.setItem(16, buildRegionIndexIcon(StockRegion.KR, krList));

        // 4행: 미국 5종 (28 배너, 29~33 종목, 34 US 지수 요약)
        ItemStack bluePane = simpleIcon(Material.LIGHT_BLUE_STAINED_GLASS_PANE, Component.text(" "), List.of());
        inv.setItem(27, bluePane);
        inv.setItem(35, bluePane);
        inv.setItem(28, simpleIcon(
                Material.BLUE_BANNER,
                plainBold("US · 미국 테마 대장주", NamedTextColor.AQUA),
                List.of(plain("반도체 · 모빌리티 · 바이오 · 금융 · 에너지", NamedTextColor.GRAY))
        ));
        List<StockEntry> usList = stockOrder.stream().filter(s -> s.region == StockRegion.US).limit(5).toList();
        for (int i = 0; i < usList.size(); i++) {
            inv.setItem(29 + i, buildStockIcon(usList.get(i), player, lockReason));
        }
        inv.setItem(34, buildRegionIndexIcon(StockRegion.US, usList));

        // 5행: 요약 바
        inv.setItem(38, buildPortfolioIcon(player));
        inv.setItem(40, buildWalletIcon(player, "좌: 1주 매수 / Shift+좌: 10주 | 우: 1주 매도 / Shift+우: 전량"));
        inv.setItem(42, buildClockIcon());

        // 6행: 네비게이션
        inv.setItem(45, simpleIcon(Material.OAK_DOOR, plainBold("◀ 메인 허브로", NamedTextColor.YELLOW), List.of()));
        inv.setItem(49, simpleIcon(Material.BARRIER, plainBold("닫기", NamedTextColor.RED), List.of()));
        inv.setItem(53, simpleIcon(Material.COMPASS, plainBold("시세 새로고침", NamedTextColor.AQUA), List.of()));
    }

    private Material categoryAccentPane(ShopCategory cat) {
        if (cat == null) return Material.GRAY_STAINED_GLASS_PANE;
        return switch (cat) {
            case FARM -> Material.LIME_STAINED_GLASS_PANE;
            case LIVESTOCK -> Material.YELLOW_STAINED_GLASS_PANE;
            case MINERAL -> Material.LIGHT_BLUE_STAINED_GLASS_PANE;
            case LOOT -> Material.PURPLE_STAINED_GLASS_PANE;
            case BLOCK -> Material.BROWN_STAINED_GLASS_PANE;
            case SPECIAL -> Material.ORANGE_STAINED_GLASS_PANE;
        };
    }

    private ItemStack buildRegionIndexIcon(StockRegion region, List<StockEntry> list) {
        double avgPct = list.isEmpty() ? 0.0
                : list.stream().mapToDouble(StockEntry::getChangePercent).average().orElse(0.0);
        NamedTextColor col = avgPct > 0.05 ? NamedTextColor.RED : (avgPct < -0.05 ? NamedTextColor.AQUA : NamedTextColor.GRAY);
        String arrow = avgPct > 0.05 ? "▲" : (avgPct < -0.05 ? "▼" : "━");
        List<Component> lore = new ArrayList<>();
        lore.add(plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        lore.add(plain("평균 등락률: ", NamedTextColor.GRAY).append(plainBold(arrow + " " + formatPercent(avgPct), col)));
        for (StockEntry s : list) {
            lore.add(plain("• " + s.displayName + " ", NamedTextColor.WHITE)
                    .append(plain(formatPercent(s.getChangePercent()), s.getChangeColor())));
        }
        return simpleIcon(
                region == StockRegion.KR ? Material.REDSTONE_TORCH : Material.SOUL_TORCH,
                plainBold(region == StockRegion.KR ? "KR 종합 지수" : "US 종합 지수",
                        region == StockRegion.KR ? NamedTextColor.RED : NamedTextColor.AQUA),
                lore
        );
    }

    private void applyGlint(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(true);
            stack.setItemMeta(meta);
        }
    }

    private void renderEditItemList(ShopGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();

        List<ShopItem> list = getItemsByCategory(holder.category);
        int maxPage = Math.max(0, (list.size() - 1) / 36);
        int safePage = (int) clampLong(holder.page, 0L, maxPage);
        holder.page = safePage;

        // 상단 0~8: 카테고리 탭
        fillRow(inv, 0, Material.BLACK_STAINED_GLASS_PANE);
        ShopCategory[] cats = ShopCategory.values();
        for (int i = 0; i < cats.length; i++) {
            ShopCategory c = cats[i];
            boolean selected = (c == holder.category);
            inv.setItem(i, simpleIcon(
                    selected ? Material.LIME_DYE : c.icon,
                    plainBold((selected ? "✔ " : "") + c.label, selected ? NamedTextColor.GREEN : c.color),
                    List.of(plain("클릭하여 편집 목록 전환", NamedTextColor.GRAY))
            ));
        }
        inv.setItem(8, simpleIcon(
                Material.BOOK,
                plainBold("주식 종목 편집", NamedTextColor.GOLD),
                List.of(plain("클릭하여 한·미 10개 주식 편집", NamedTextColor.GRAY))
        ));

        // 9~44: 편집 대상 품목
        int start = safePage * 36;
        int end = Math.min(list.size(), start + 36);
        for (int i = start; i < end; i++) {
            ShopItem item = list.get(i);
            List<Component> lore = List.of(
                    plain("키: " + item.key + " | ID: " + item.material.name(), NamedTextColor.DARK_GRAY),
                    plain("기준 구매가: " + formatMoney(item.baseBuy), NamedTextColor.GOLD),
                    plain("기준 판매가: " + (item.buyOnly ? "구매 전용" : formatMoney(item.baseSell)), NamedTextColor.GREEN),
                    plain("범위(구매): " + formatNumber(item.minBuy) + " ~ " + formatNumber(item.maxBuy) + "원", NamedTextColor.GRAY),
                    plain("변동폭: ±" + Math.round(item.volatility * 100) + "%", NamedTextColor.AQUA),
                    Component.empty(),
                    plain("▶ 클릭하여 상세 수정 / 삭제", NamedTextColor.YELLOW)
            );
            inv.setItem(9 + (i - start), simpleIcon(item.material, plainBold(item.displayName, NamedTextColor.WHITE), lore));
        }

        // 하단 관리 바
        fillRow(inv, 5, Material.GRAY_STAINED_GLASS_PANE);
        if (safePage > 0) {
            inv.setItem(45, simpleIcon(Material.ARROW, plain("◀ 이전", NamedTextColor.YELLOW), List.of()));
        }
        inv.setItem(47, simpleIcon(
                Material.EMERALD,
                plainBold("+ 현재 카테고리에 품목 추가", NamedTextColor.GREEN),
                List.of(
                        plain("추가할 아이템을 손에 든 채 클릭하세요!", NamedTextColor.GRAY),
                        plain("채팅에 한글 이름만 치면 자동 등록됩니다.", NamedTextColor.AQUA)
                )
        ));
        inv.setItem(49, simpleIcon(
                Material.BELL,
                plainBold("06:00 시세 즉시 갱신", NamedTextColor.GOLD),
                List.of(plain("뉴스 및 수요·공급을 반영해 즉시 갱신합니다.", NamedTextColor.GRAY))
        ));
        inv.setItem(51, simpleIcon(
                Material.RECOVERY_COMPASS,
                plainBold("config.yml 리로드", NamedTextColor.AQUA),
                List.of(plain("현재 시세/데이터를 유지하며 설정만 다시 읽습니다.", NamedTextColor.GRAY))
        ));
        inv.setItem(52, simpleIcon(Material.BARRIER, plain("닫기", NamedTextColor.RED), List.of()));
        if (safePage < maxPage) {
            inv.setItem(53, simpleIcon(Material.ARROW, plain("다음 ▶", NamedTextColor.YELLOW), List.of()));
        }
    }

    private void renderEditStockList(ShopGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();

        fillRow(inv, 0, Material.BLACK_STAINED_GLASS_PANE);
        ShopCategory[] cats = ShopCategory.values();
        for (int i = 0; i < cats.length; i++) {
            ShopCategory c = cats[i];
            inv.setItem(i, simpleIcon(
                    c.icon,
                    plainBold(c.label, c.color),
                    List.of(plain("클릭하여 상점 품목 편집으로 전환", NamedTextColor.GRAY))
            ));
        }
        inv.setItem(8, simpleIcon(
                Material.LIME_DYE,
                plainBold("✔ 주식 종목 편집", NamedTextColor.GREEN),
                List.of(plain("현재 선택됨", NamedTextColor.GRAY))
        ));

        for (int i = 0; i < stockOrder.size() && i < 36; i++) {
            StockEntry stock = stockOrder.get(i);
            List<Component> lore = List.of(
                    plain(stock.region.label + " · " + stock.theme.label, NamedTextColor.GRAY),
                    plain("기준가: " + formatMoney(stock.basePrice) + " (현재 " + formatMoney(stock.currentPrice) + ")", NamedTextColor.GOLD),
                    plain("범위: " + formatNumber(stock.minPrice) + " ~ " + formatNumber(stock.maxPrice) + "원", NamedTextColor.GRAY),
                    plain("변동폭: ±" + Math.round(stock.volatility * 100) + "%", NamedTextColor.AQUA),
                    Component.empty(),
                    plain("▶ 클릭하여 기준가·범위·이름 수정", NamedTextColor.YELLOW)
            );
            inv.setItem(9 + i, simpleIcon(stock.icon, plainBold(stock.displayName, NamedTextColor.WHITE), lore));
        }

        fillRow(inv, 5, Material.GRAY_STAINED_GLASS_PANE);
        inv.setItem(49, simpleIcon(Material.BELL, plainBold("06:00 시세 즉시 갱신", NamedTextColor.GOLD), List.of()));
        inv.setItem(51, simpleIcon(Material.RECOVERY_COMPASS, plainBold("config.yml 리로드", NamedTextColor.AQUA), List.of()));
        inv.setItem(52, simpleIcon(Material.BARRIER, plain("닫기", NamedTextColor.RED), List.of()));
    }

    private void renderEditItemDetail(ShopGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);

        ShopItem item = shopItems.get(holder.targetKey);
        if (item == null) {
            inv.setItem(13, simpleIcon(Material.BARRIER, plain("품목을 찾을 수 없습니다.", NamedTextColor.RED), List.of()));
            inv.setItem(18, simpleIcon(Material.ARROW, plain("◀ 목록으로", NamedTextColor.YELLOW), List.of()));
            return;
        }

        inv.setItem(4, simpleIcon(
                item.material,
                plainBold(item.displayName, NamedTextColor.GOLD),
                List.of(
                        plain("카테고리: " + item.category.label, item.category.color),
                        plain("구매 기준가: " + formatMoney(item.baseBuy) + " (현재 " + formatMoney(item.currentBuy) + ")", NamedTextColor.GOLD),
                        plain("판매 기준가: " + (item.buyOnly ? "구매 전용" : formatMoney(item.baseSell) + " (현재 " + formatMoney(item.currentSell) + ")"), NamedTextColor.GREEN),
                        plain("범위(구매): " + formatNumber(item.minBuy) + "~" + formatNumber(item.maxBuy) + "원 | ±" + Math.round(item.volatility * 100) + "%", NamedTextColor.GRAY)
                )
        ));

        inv.setItem(10, simpleIcon(Material.GOLD_INGOT, plainBold("기준 구매가 변경", NamedTextColor.GOLD),
                List.of(plain("현재: " + formatMoney(item.baseBuy), NamedTextColor.GRAY), plain("클릭 후 채팅에 숫자 입력", NamedTextColor.YELLOW))));
        inv.setItem(11, simpleIcon(Material.EMERALD, plainBold("기준 판매가 변경", NamedTextColor.GREEN),
                List.of(plain("현재: " + (item.buyOnly ? "구매 전용" : formatMoney(item.baseSell)), NamedTextColor.GRAY), plain("클릭 후 채팅에 숫자 입력", NamedTextColor.YELLOW))));
        inv.setItem(12, simpleIcon(Material.COMPARATOR, plainBold("하한가 / 상한가 변경", NamedTextColor.AQUA),
                List.of(
                        plain("좌클릭: 하한가 (" + formatNumber(item.minBuy) + "원)", NamedTextColor.GRAY),
                        plain("우클릭: 상한가 (" + formatNumber(item.maxBuy) + "원)", NamedTextColor.GRAY)
                )));
        inv.setItem(13, simpleIcon(Material.FEATHER, plainBold("변동폭 변경 (%)", NamedTextColor.LIGHT_PURPLE),
                List.of(plain("현재: ±" + Math.round(item.volatility * 100) + "%", NamedTextColor.GRAY), plain("예: 20 입력 시 ±20%", NamedTextColor.YELLOW))));
        inv.setItem(14, simpleIcon(
                item.buyOnly ? Material.REDSTONE_TORCH : Material.LEVER,
                plainBold("구매 전용 토글", item.buyOnly ? NamedTextColor.RED : NamedTextColor.GREEN),
                List.of(plain("현재 상태: " + (item.buyOnly ? "구매 전용 (판매 불가)" : "일반 (구매+판매 가능)"), NamedTextColor.GRAY), plain("클릭하여 전환", NamedTextColor.YELLOW))
        ));
        inv.setItem(15, simpleIcon(Material.NAME_TAG, plainBold("한글 이름 변경", NamedTextColor.WHITE),
                List.of(plain("현재: " + item.displayName, NamedTextColor.GRAY), plain("클릭 후 채팅에 새 이름 입력", NamedTextColor.YELLOW))));
        inv.setItem(16, simpleIcon(item.category.icon, plainBold("카테고리 이동", item.category.color),
                List.of(plain("현재: " + item.category.label, NamedTextColor.GRAY), plain("클릭하여 다음 카테고리로 이동", NamedTextColor.YELLOW))));

        inv.setItem(18, simpleIcon(Material.ARROW, plain("◀ 목록으로", NamedTextColor.YELLOW), List.of()));
        inv.setItem(26, simpleIcon(Material.TNT, plainBold("품목 삭제", NamedTextColor.RED),
                List.of(plain("실수 방지를 위해", NamedTextColor.GRAY), plain("Shift + 우클릭 시 즉시 삭제됩니다!", NamedTextColor.RED))));
    }

    private void renderEditStockDetail(ShopGuiHolder holder) {
        Inventory inv = holder.getInventory();
        inv.clear();
        fillBackground(inv, Material.GRAY_STAINED_GLASS_PANE);

        StockEntry stock = stocks.get(holder.targetKey);
        if (stock == null) {
            inv.setItem(13, simpleIcon(Material.BARRIER, plain("종목을 찾을 수 없습니다.", NamedTextColor.RED), List.of()));
            inv.setItem(18, simpleIcon(Material.ARROW, plain("◀ 목록으로", NamedTextColor.YELLOW), List.of()));
            return;
        }

        inv.setItem(4, simpleIcon(
                stock.icon,
                plainBold(stock.displayName, NamedTextColor.GOLD),
                List.of(
                        plain(stock.region.label + " · " + stock.theme.label, NamedTextColor.GRAY),
                        plain("기준가: " + formatMoney(stock.basePrice) + " (현재 " + formatMoney(stock.currentPrice) + ")", NamedTextColor.GOLD),
                        plain("범위: " + formatNumber(stock.minPrice) + "~" + formatNumber(stock.maxPrice) + "원 | ±" + Math.round(stock.volatility * 100) + "%", NamedTextColor.GRAY)
                )
        ));

        inv.setItem(11, simpleIcon(Material.GOLD_INGOT, plainBold("기준가 변경", NamedTextColor.GOLD),
                List.of(plain("현재: " + formatMoney(stock.basePrice), NamedTextColor.GRAY), plain("클릭 후 채팅에 숫자 입력", NamedTextColor.YELLOW))));
        inv.setItem(12, simpleIcon(Material.COMPARATOR, plainBold("하한가 / 상한가 변경", NamedTextColor.AQUA),
                List.of(
                        plain("좌클릭: 하한가 (" + formatNumber(stock.minPrice) + "원)", NamedTextColor.GRAY),
                        plain("우클릭: 상한가 (" + formatNumber(stock.maxPrice) + "원)", NamedTextColor.GRAY)
                )));
        inv.setItem(14, simpleIcon(Material.FEATHER, plainBold("변동폭 변경 (%)", NamedTextColor.LIGHT_PURPLE),
                List.of(plain("현재: ±" + Math.round(stock.volatility * 100) + "%", NamedTextColor.GRAY), plain("예: 18 입력 시 ±18%", NamedTextColor.YELLOW))));
        inv.setItem(15, simpleIcon(Material.NAME_TAG, plainBold("종목명 변경", NamedTextColor.WHITE),
                List.of(plain("현재: " + stock.displayName, NamedTextColor.GRAY), plain("클릭 후 채팅에 새 이름 입력", NamedTextColor.YELLOW))));
        inv.setItem(18, simpleIcon(Material.ARROW, plain("◀ 목록으로", NamedTextColor.YELLOW), List.of()));
    }

    // =========================================================================
    // GUI 아이콘 빌더 (주식 카드 / 뉴스 / 스파크라인 / 뱃지)
    // =========================================================================

    private ItemStack buildCategoryButton(ShopCategory cat) {
        List<ShopItem> list = getItemsByCategory(cat);
        double avgPct = list.isEmpty() ? 0.0
                : list.stream().mapToDouble(ShopItem::getChangePercent).average().orElse(0.0);
        NamedTextColor avgCol = avgPct > 0.05 ? NamedTextColor.RED : (avgPct < -0.05 ? NamedTextColor.AQUA : NamedTextColor.GRAY);
        String roleTag = switch (cat) {
            case FARM -> "저점 보장 · 안정 수익";
            case LIVESTOCK -> "목장 교환소 시너지";
            case MINERAL -> "균형 성장 · 강화 자금";
            case LOOT -> "탐험 · 사냥 보상";
            case BLOCK -> "건축 자재 · 시세 순환";
            case SPECIAL -> "하이엔드 특별 진열";
        };
        List<Component> lore = List.of(
                plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY),
                plain(cat.description, NamedTextColor.WHITE),
                plain("특징: " + roleTag, NamedTextColor.AQUA),
                plain("품목: " + list.size() + "종 | 평균 등락 ", NamedTextColor.GRAY)
                        .append(plain(formatPercent(avgPct), avgCol)),
                Component.empty(),
                plain("▶ 클릭하여 상점 열기", NamedTextColor.YELLOW)
        );
        return simpleIcon(cat.icon, plainBold("✦ " + cat.label, cat.color), lore);
    }

    private ItemStack buildElytraSpotlightIcon(ShopItem elytra) {
        double pct = elytra.getChangePercent();
        NamedTextColor changeColor = elytra.getChangeColor();
        String arrow = pct > 0.05 ? "▲" : (pct < -0.05 ? "▼" : "━");

        List<Component> lore = new ArrayList<>();
        lore.add(plain("초 하이엔드 로망 아이템 (구매 전용)", NamedTextColor.GOLD));
        lore.add(plain("현재 특가: ", NamedTextColor.GRAY)
                .append(plain(formatMoney(elytra.currentBuy), NamedTextColor.YELLOW)));
        lore.add(plain("전일 대비: ", NamedTextColor.GRAY)
                .append(plain(arrow + " " + formatPercent(pct), changeColor)));
        lore.add(plain("변동 범위: " + formatNumber(elytra.minBuy) + "~" + formatNumber(elytra.maxBuy) + "원", NamedTextColor.DARK_GRAY));
        lore.add(plain("최근 흐름: " + buildSparkline(elytra.history), NamedTextColor.AQUA));
        String badges = buildItemBadges(elytra);
        if (!badges.isEmpty()) {
            lore.add(plain(badges, NamedTextColor.LIGHT_PURPLE));
        }
        lore.add(Component.empty());
        lore.add(plain("▶ 좌클릭: 겉날개 1개 구매", NamedTextColor.GREEN));
        lore.add(plain("※ 겉날개는 상점에 판매할 수 없습니다.", NamedTextColor.DARK_GRAY));

        return simpleIcon(Material.ELYTRA, plainBold("✨ 특별 진열 · 겉날개", NamedTextColor.GOLD), lore);
    }

    private ItemStack buildShopItemIcon(ShopItem item, Player player) {
        double pct = item.getChangePercent();
        NamedTextColor changeColor = item.getChangeColor();
        long diff = item.currentBuy - item.previousBuy;
        String arrow = pct > 0.05 ? "▲" : (pct < -0.05 ? "▼" : "━");

        List<Component> lore = new ArrayList<>();
        String badges = buildItemBadges(item);
        if (!badges.isEmpty()) {
            lore.add(plain(badges, NamedTextColor.LIGHT_PURPLE));
        }
        lore.add(plain("구매가: ", NamedTextColor.GRAY)
                .append(plain(formatMoney(item.currentBuy), NamedTextColor.GOLD)));
        if (item.buyOnly) {
            lore.add(plain("판매가: ", NamedTextColor.GRAY)
                    .append(plain("구매 전용 (판매 불가)", NamedTextColor.RED)));
        } else {
            lore.add(plain("판매가: ", NamedTextColor.GRAY)
                    .append(plain(formatMoney(item.currentSell), NamedTextColor.GREEN)));
        }
        lore.add(plain("전일 대비: ", NamedTextColor.GRAY)
                .append(plain(arrow + " " + formatSignedMoney(diff) + " (" + formatPercent(pct) + ")", changeColor)));
        lore.add(plain("기준가: " + formatNumber(item.baseBuy) + " / " + (item.buyOnly ? "-" : formatNumber(item.baseSell))
                + "원  (범위 " + formatNumber(item.minBuy) + "~" + formatNumber(item.maxBuy) + ")", NamedTextColor.DARK_GRAY));
        lore.add(plain("흐름: ", NamedTextColor.DARK_GRAY)
                .append(plain(buildSparkline(item.history), NamedTextColor.AQUA)));
        lore.add(plain("어제 거래: 구매 " + formatNumber(item.boughtYesterday) + " / 판매 " + formatNumber(item.soldYesterday), NamedTextColor.DARK_GRAY));

        if (!item.buyOnly) {
            int owned = countPlainItems(player, item.material);
            lore.add(plain("내 보유량(일반): " + owned + "개", NamedTextColor.GRAY));
        }

        lore.add(Component.empty());
        lore.add(plain("▶ 좌클릭: 1개 구매 / Shift+좌클릭: 1묶음 구매", NamedTextColor.YELLOW));
        if (!item.buyOnly) {
            lore.add(plain("▶ 우클릭: 1개 판매 / Shift+우클릭: 전량 판매", NamedTextColor.AQUA));
        }

        return simpleIcon(item.material, plainBold(item.displayName, NamedTextColor.WHITE), lore);
    }

    private ItemStack buildStockIcon(StockEntry stock, Player player, String buyLockReason) {
        double pct = stock.getChangePercent();
        NamedTextColor changeColor = stock.getChangeColor();
        long diff = stock.currentPrice - stock.previousPrice;
        String arrow = pct > 0.05 ? "▲" : (pct < -0.05 ? "▼" : "━");

        List<Component> lore = new ArrayList<>();
        lore.add(plain("━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        lore.add(plain(stock.region.label + " · 테마: " + stock.theme.label, NamedTextColor.DARK_GRAY));
        String badges = buildStockBadges(stock);
        if (!badges.isEmpty()) {
            lore.add(plain(badges, NamedTextColor.LIGHT_PURPLE));
        }
        lore.add(plain("현재가: ", NamedTextColor.GRAY)
                .append(plainBold(formatMoney(stock.currentPrice), NamedTextColor.GOLD)));
        lore.add(plain("전일 대비: ", NamedTextColor.GRAY)
                .append(plain(arrow + " " + formatSignedMoney(diff) + " (" + formatPercent(pct) + ")", changeColor)));
        lore.add(plain("기준가: " + formatNumber(stock.basePrice) + "원 | 범위 " + formatNumber(stock.minPrice) + "~" + formatNumber(stock.maxPrice), NamedTextColor.DARK_GRAY));
        lore.add(plain("7일 흐름: ", NamedTextColor.DARK_GRAY)
                .append(plain(buildSparkline(stock.history), NamedTextColor.AQUA)));
        lore.add(plain("어제 거래: 매수 " + stock.boughtYesterday + "주 / 매도 " + stock.soldYesterday + "주", NamedTextColor.DARK_GRAY));

        StockHolding holding = getHolding(player.getUniqueId(), stock.key);
        boolean hasShares = holding != null && holding.shares > 0;
        if (hasShares) {
            double eval = holding.shares * (double) stock.currentPrice;
            double cost = holding.shares * holding.avgPrice;
            double pnl = eval - cost;
            double pnlPct = (cost > 0.0) ? (pnl / cost) * 100.0 : 0.0;
            NamedTextColor pnlColor = pnl > 0.5 ? NamedTextColor.RED : (pnl < -0.5 ? NamedTextColor.AQUA : NamedTextColor.GRAY);
            lore.add(Component.empty());
            lore.add(plain("보유: " + holding.shares + (maxSharesPerStock > 0 ? "/" + maxSharesPerStock : "")
                    + "주 (평단 " + formatMoney(holding.avgPrice) + ")", NamedTextColor.YELLOW));
            lore.add(plain("평가손익: ", NamedTextColor.GRAY)
                    .append(plainBold(formatSignedMoney(Math.round(pnl)) + " (" + formatPercent(pnlPct) + ")", pnlColor)));
        }

        lore.add(Component.empty());
        if (buyLockReason != null) {
            lore.add(plainBold("⛔ 현재 신규 매수 제한 구간", NamedTextColor.RED));
        } else {
            lore.add(plain("▶ 좌클릭: 1주 매수 / Shift+좌클릭: 최대 10주 매수", NamedTextColor.YELLOW));
        }
        lore.add(plain("▶ 우클릭: 1주 매도 / Shift+우클릭: 전량 매도", NamedTextColor.AQUA));
        lore.add(plain("※ 매도 시 거래세 " + formatFeePercent(stockSellFeeRate) + " 적용", NamedTextColor.DARK_GRAY));

        ItemStack icon = simpleIcon(stock.icon, plainBold(stock.displayName, hasShares ? NamedTextColor.GOLD : NamedTextColor.WHITE), lore);
        if (hasShares) applyGlint(icon);
        return icon;
    }

    private ItemStack buildNewsIcon() {
        NewsEvent news = getCurrentNews();
        List<Component> lore = new ArrayList<>();
        if (news != null) {
            lore.add(plain(news.title, NamedTextColor.GOLD));
            lore.add(plain(news.headline, NamedTextColor.WHITE));
        } else {
            lore.add(plain("평온한 장세", NamedTextColor.AQUA));
            lore.add(plain("특별한 뉴스 없이 개별 수급대로 움직입니다.", NamedTextColor.GRAY));
        }
        if (!pendingRumorText.isEmpty()) {
            lore.add(Component.empty());
            lore.add(plain("[저녁 찌라시] " + pendingRumorText, NamedTextColor.LIGHT_PURPLE));
        }
        String seasonKo = formatKoreanSeason(getCurrentSeasonName());
        if (seasonKo != null) {
            lore.add(Component.empty());
            lore.add(plain("현재 계절: " + seasonKo + " (계절 맞춤 뉴스 자동 연계 중)", NamedTextColor.GREEN));
        }
        lore.add(Component.empty());
        lore.add(plain("매일 마크 시간 06:00(수면 스킵 포함) 개장!", NamedTextColor.DARK_GRAY));
        return simpleIcon(Material.PAPER, plainBold("오늘의 시장 속보", NamedTextColor.GOLD), lore);
    }

    private ItemStack buildTopMoversIcon(boolean gainers) {
        List<ShopItem> movers = getTopMovers(gainers, 3);
        List<Component> lore = new ArrayList<>();
        if (movers.isEmpty()) {
            lore.add(plain("집계된 종목이 없습니다.", NamedTextColor.GRAY));
        } else {
            for (int i = 0; i < movers.size(); i++) {
                ShopItem it = movers.get(i);
                lore.add(plain((i + 1) + ". " + it.displayName + " ", NamedTextColor.WHITE)
                        .append(plain(formatPercent(it.getChangePercent()), it.getChangeColor())));
            }
        }
        return simpleIcon(
                gainers ? Material.REDSTONE : Material.LAPIS_LAZULI,
                plainBold(gainers ? "오늘의 급등 TOP 3" : "오늘의 급락 TOP 3", gainers ? NamedTextColor.RED : NamedTextColor.AQUA),
                lore
        );
    }

    private ItemStack buildWalletIcon(Player player, String tip) {
        return simpleIcon(
                Material.SUNFLOWER,
                plainBold("내 지갑", NamedTextColor.YELLOW),
                List.of(
                        plain("연동 경제: " + getEconomyName(), NamedTextColor.GRAY),
                        plain("보유 잔고: ", NamedTextColor.GRAY).append(plain(formatMoney(getBalance(player)), NamedTextColor.GREEN)),
                        Component.empty(),
                        plain(tip, NamedTextColor.DARK_GRAY)
                )
        );
    }

    private ItemStack buildPortfolioIcon(Player player) {
        double eval = 0.0;
        double cost = 0.0;
        int totalShares = 0;
        Map<String, StockHolding> map = portfolios.get(player.getUniqueId());
        if (map != null) {
            for (Map.Entry<String, StockHolding> e : map.entrySet()) {
                StockEntry stk = stocks.get(e.getKey());
                if (stk != null && e.getValue().shares > 0) {
                    totalShares += e.getValue().shares;
                    eval += e.getValue().shares * (double) stk.currentPrice;
                    cost += e.getValue().shares * e.getValue().avgPrice;
                }
            }
        }
        double pnl = eval - cost;
        double pct = cost > 0.0 ? (pnl / cost) * 100.0 : 0.0;
        NamedTextColor pnlColor = pnl > 0.5 ? NamedTextColor.RED : (pnl < -0.5 ? NamedTextColor.AQUA : NamedTextColor.GRAY);

        return simpleIcon(
                Material.ENDER_CHEST,
                plainBold("내 주식 포트폴리오", NamedTextColor.GOLD),
                List.of(
                        plain("총 보유 수량: " + totalShares + "주", NamedTextColor.GRAY),
                        plain("총 평가 금액: " + formatMoney(eval), NamedTextColor.YELLOW),
                        plain("총 평가 손익: ", NamedTextColor.GRAY)
                                .append(plain(formatSignedMoney(Math.round(pnl)) + " (" + formatPercent(pct) + ")", pnlColor))
                )
        );
    }

    private ItemStack buildClockIcon() {
        World world = getReferenceWorld();
        String mcClock = world != null ? formatMinecraftClock(world.getTime()) : "??:??";
        String remain = world != null ? formatTimeUntilSix(world.getTime()) : "알 수 없음";
        long dayNum = world != null ? Math.floorDiv(world.getFullTime(), TICKS_PER_DAY) + 1L : 1L;
        return simpleIcon(
                Material.CLOCK,
                plainBold("시장 시계", NamedTextColor.AQUA),
                List.of(
                        plain("마크 시간: " + dayNum + "일차 " + mcClock, NamedTextColor.WHITE),
                        plain("다음 06:00 변동까지: 약 " + remain, NamedTextColor.AQUA),
                        plain("침대 수면 스킵 시 즉시 개장!", NamedTextColor.DARK_GRAY)
                )
        );
    }

    private ItemStack buildCategorySellAllIcon(ShopCategory category, Player player) {
        int totalCount = 0;
        long totalValue = 0L;
        for (ShopItem item : getItemsByCategory(category)) {
            if (item.buyOnly) {
                continue;
            }
            int owned = countPlainItems(player, item.material);
            if (owned > 0) {
                totalCount += owned;
                totalValue += (long) owned * item.currentSell;
            }
        }
        List<Component> lore = List.of(
                plain("인벤토리의 일반 " + category.label + " 아이템을 한 번에 판매합니다.", NamedTextColor.GRAY),
                plain("(이름·강화가 붙은 장비와 구매 전용 품목은 제외)", NamedTextColor.DARK_GRAY),
                Component.empty(),
                plain("판매 가능: " + totalCount + "개 (예상 " + formatMoney(totalValue) + ")", NamedTextColor.GREEN),
                plain("▶ Shift + 좌클릭으로 일괄 판매", NamedTextColor.YELLOW)
        );
        return simpleIcon(Material.CHEST, plainBold(category.label + " 일괄 판매", NamedTextColor.GREEN), lore);
    }

    private String buildItemBadges(ShopItem item) {
        List<String> badges = new ArrayList<>();
        if (item.buyOnly) badges.add("[구매 전용]");
        if (item.currentBuy >= item.maxBuy) badges.add("[상한가]");
        else if (item.currentBuy <= item.minBuy) badges.add("[하한가]");
        if (item.lastNewsAffected) badges.add("[뉴스 영향]");
        long net = item.boughtYesterday - item.soldYesterday;
        if (net >= 32) badges.add("[인기 매수]");
        else if (net <= -32) badges.add("[공급 과잉]");
        return String.join(" ", badges);
    }

    private String buildStockBadges(StockEntry stock) {
        List<String> badges = new ArrayList<>();
        if (stock.currentPrice >= stock.maxPrice) badges.add("[상한가]");
        else if (stock.currentPrice <= stock.minPrice) badges.add("[하한가]");
        if (stock.lastNewsAffected) badges.add("[뉴스 영향]");
        long net = stock.boughtYesterday - stock.soldYesterday;
        if (net >= 10) badges.add("[매수세]");
        else if (net <= -10) badges.add("[매도세]");
        return String.join(" ", badges);
    }

    private String buildSparkline(List<Long> history) {
        if (history.isEmpty()) {
            return "━";
        }
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (long v : history) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        if (max == min) {
            return SPARK_BLOCKS[3].repeat(history.size());
        }
        StringBuilder sb = new StringBuilder();
        for (long v : history) {
            int idx = (int) Math.round(((v - min) / (double) (max - min)) * (SPARK_BLOCKS.length - 1));
            idx = Math.max(0, Math.min(SPARK_BLOCKS.length - 1, idx));
            sb.append(SPARK_BLOCKS[idx]);
        }
        return sb.toString();
    }

    // =========================================================================
    // GUI 클릭 및 드래그 이벤트 처리
    // =========================================================================

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ShopGuiHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ShopGuiHolder holder)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null
                || !event.getClickedInventory().equals(event.getView().getTopInventory())) {
            return;
        }
        if (event.getClick() == ClickType.DOUBLE_CLICK) {
            return;
        }

        int slot = event.getSlot();
        ClickType click = event.getClick();

        switch (holder.type) {
            case MAIN_HUB -> handleMainHubClick(player, slot);
            case CATEGORY -> handleCategoryClick(player, holder, slot, click);
            case STOCKS -> handleStockClick(player, holder, slot, click);
            case EDIT_ITEM_LIST -> handleEditItemListClick(player, holder, slot);
            case EDIT_STOCK_LIST -> handleEditStockListClick(player, slot);
            case EDIT_ITEM_DETAIL -> handleEditItemDetailClick(player, holder, slot, click);
            case EDIT_STOCK_DETAIL -> handleEditStockDetailClick(player, holder, slot, click);
        }
    }

    private void handleMainHubClick(Player player, int slot) {
        switch (slot) {
            case 10 -> openCategoryGui(player, ShopCategory.FARM, 0);
            case 11 -> openCategoryGui(player, ShopCategory.LIVESTOCK, 0);
            case 12 -> openCategoryGui(player, ShopCategory.MINERAL, 0);
            case 19 -> openCategoryGui(player, ShopCategory.LOOT, 0);
            case 20 -> openCategoryGui(player, ShopCategory.BLOCK, 0);
            case 15 -> openStockGui(player);
            case 24 -> {
                ShopItem elytra = shopItems.get("elytra");
                if (elytra != null) {
                    handleBuyItem(player, elytra, 1);
                    renderMainHub((ShopGuiHolder) player.getOpenInventory().getTopInventory().getHolder(), player);
                } else {
                    openCategoryGui(player, ShopCategory.SPECIAL, 0);
                }
            }
            case 49 -> player.closeInventory();
            default -> {
                return;
            }
        }
        if (slot != 24 && slot != 49) {
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.45f, 1.1f);
        }
    }

    private void handleCategoryClick(Player player, ShopGuiHolder holder, int slot, ClickType click) {
        // 상단 카테고리 즉시 전환 탭 (슬롯 1~5)
        if (slot >= 1 && slot <= MAIN_CATEGORIES.length) {
            ShopCategory next = MAIN_CATEGORIES[slot - 1];
            if (next != holder.category) {
                openCategoryGui(player, next, 0);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.45f, 1.2f);
            }
            return;
        }

        List<ShopItem> list = getItemsByCategory(holder.category);
        int perPage = CATEGORY_SHOWCASE_SLOTS.length;
        int maxPage = Math.max(0, (list.size() - 1) / perPage);

        if (slot == 45 && holder.page > 0) {
            openCategoryGui(player, holder.category, holder.page - 1);
            return;
        }
        if (slot == 47) {
            openMainHub(player);
            return;
        }
        if (slot == 51 && click == ClickType.SHIFT_LEFT) {
            handleSellAllInCategory(player, holder.category);
            renderCategoryGui(holder, player);
            return;
        }
        if (slot == 53 && holder.page < maxPage) {
            openCategoryGui(player, holder.category, holder.page + 1);
            return;
        }

        int pos = -1;
        for (int i = 0; i < CATEGORY_SHOWCASE_SLOTS.length; i++) {
            if (CATEGORY_SHOWCASE_SLOTS[i] == slot) {
                pos = i;
                break;
            }
        }
        if (pos < 0) {
            return;
        }

        int idx = holder.page * perPage + pos;
        if (idx < 0 || idx >= list.size()) {
            return;
        }

        ShopItem item = list.get(idx);
        if (click == ClickType.LEFT) {
            handleBuyItem(player, item, 1);
        } else if (click == ClickType.SHIFT_LEFT) {
            handleBuyItem(player, item, item.material.getMaxStackSize());
        } else if (click == ClickType.RIGHT) {
            handleSellItem(player, item, 1);
        } else if (click == ClickType.SHIFT_RIGHT) {
            handleSellItem(player, item, Integer.MAX_VALUE);
        } else {
            return;
        }
        renderCategoryGui(holder, player);
    }

    private void handleStockClick(Player player, ShopGuiHolder holder, int slot, ClickType click) {
        if (slot == 45) {
            openMainHub(player);
            return;
        }
        if (slot == 49) {
            player.closeInventory();
            return;
        }
        if (slot == 53) {
            renderStockGui(holder, player);
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.3f);
            return;
        }

        StockEntry target = null;
        if (slot >= 11 && slot <= 15) {
            List<StockEntry> kr = stockOrder.stream().filter(s -> s.region == StockRegion.KR).limit(5).toList();
            int i = slot - 11;
            if (i < kr.size()) target = kr.get(i);
        } else if (slot >= 29 && slot <= 33) {
            List<StockEntry> us = stockOrder.stream().filter(s -> s.region == StockRegion.US).limit(5).toList();
            int i = slot - 29;
            if (i < us.size()) target = us.get(i);
        }
        if (target == null) {
            return;
        }

        if (click == ClickType.LEFT) {
            handleBuyStock(player, target, 1);
        } else if (click == ClickType.SHIFT_LEFT) {
            handleBuyStock(player, target, 10);
        } else if (click == ClickType.RIGHT) {
            handleSellStock(player, target, 1);
        } else if (click == ClickType.SHIFT_RIGHT) {
            handleSellStock(player, target, Integer.MAX_VALUE);
        } else {
            return;
        }
        renderStockGui(holder, player);
    }

    // =========================================================================
    // OP 인게임 편집기 GUI 클릭 및 채팅 입력 처리
    // =========================================================================

    private void handleEditItemListClick(Player player, ShopGuiHolder holder, int slot) {
        if (!player.hasPermission("stockshop.admin")) {
            player.closeInventory();
            return;
        }

        ShopCategory[] cats = ShopCategory.values();
        if (slot >= 0 && slot < cats.length) {
            openEditHub(player, cats[slot], false, 0);
            return;
        }
        if (slot == 8) {
            openEditHub(player, holder.category, true, 0);
            return;
        }

        List<ShopItem> list = getItemsByCategory(holder.category);
        int maxPage = Math.max(0, (list.size() - 1) / 36);

        if (slot == 45 && holder.page > 0) {
            openEditHub(player, holder.category, false, holder.page - 1);
            return;
        }
        if (slot == 47) {
            startEditSession(player, new EditSession(
                    EditField.ADD_ITEM, holder.category.name(), holder.category,
                    System.currentTimeMillis() + EDIT_SESSION_TIMEOUT_MS
            ));
            player.sendMessage(Component.text("[편집] 추가할 아이템을 손에 들고 채팅에 한글 이름을 입력하세요. (취소: 취소)", NamedTextColor.AQUA));
            return;
        }
        if (slot == 49) {
            updateMarketPrices(true);
            renderEditItemList(holder);
            player.sendMessage(Component.text("[관리자] 전 품목·주식 시세를 즉시 갱신했습니다.", NamedTextColor.GREEN));
            return;
        }
        if (slot == 51) {
            reloadConfig();
            loadSettings();
            loadNewsPool();
            loadShopItems();
            loadStocks();
            renderEditItemList(holder);
            player.sendMessage(Component.text("[관리자] config.yml을 다시 불러왔습니다.", NamedTextColor.GREEN));
            return;
        }
        if (slot == 52) {
            player.closeInventory();
            return;
        }
        if (slot == 53 && holder.page < maxPage) {
            openEditHub(player, holder.category, false, holder.page + 1);
            return;
        }

        if (slot >= 9 && slot < 45) {
            int idx = holder.page * 36 + (slot - 9);
            if (idx >= 0 && idx < list.size()) {
                openEditItemDetail(player, list.get(idx));
            }
        }
    }

    private void handleEditStockListClick(Player player, int slot) {
        if (!player.hasPermission("stockshop.admin")) {
            player.closeInventory();
            return;
        }

        ShopCategory[] cats = ShopCategory.values();
        if (slot >= 0 && slot < cats.length) {
            openEditHub(player, cats[slot], false, 0);
            return;
        }
        if (slot == 49) {
            updateMarketPrices(true);
            renderEditStockList((ShopGuiHolder) player.getOpenInventory().getTopInventory().getHolder());
            player.sendMessage(Component.text("[관리자] 전 품목·주식 시세를 즉시 갱신했습니다.", NamedTextColor.GREEN));
            return;
        }
        if (slot == 51) {
            reloadConfig();
            loadSettings();
            loadNewsPool();
            loadShopItems();
            loadStocks();
            renderEditStockList((ShopGuiHolder) player.getOpenInventory().getTopInventory().getHolder());
            player.sendMessage(Component.text("[관리자] config.yml을 다시 불러왔습니다.", NamedTextColor.GREEN));
            return;
        }
        if (slot == 52) {
            player.closeInventory();
            return;
        }
        if (slot >= 9 && slot < 45) {
            int idx = slot - 9;
            if (idx >= 0 && idx < stockOrder.size()) {
                openEditStockDetail(player, stockOrder.get(idx));
            }
        }
    }

    private void handleEditItemDetailClick(Player player, ShopGuiHolder holder, int slot, ClickType click) {
        if (!player.hasPermission("stockshop.admin")) {
            player.closeInventory();
            return;
        }
        ShopItem item = shopItems.get(holder.targetKey);
        if (slot == 18 || item == null) {
            openEditHub(player, holder.category != null ? holder.category : ShopCategory.FARM, false, 0);
            return;
        }

        long expire = System.currentTimeMillis() + EDIT_SESSION_TIMEOUT_MS;
        switch (slot) {
            case 10 -> {
                startEditSession(player, new EditSession(EditField.ITEM_BASE_BUY, item.key, item.category, expire));
                player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 새 기준 구매가를 입력하세요. (취소: 취소)", NamedTextColor.GOLD));
            }
            case 11 -> {
                if (item.buyOnly) {
                    player.sendMessage(errorMsg("구매 전용 품목입니다. 먼저 구매 전용 토글을 해제하세요."));
                    return;
                }
                startEditSession(player, new EditSession(EditField.ITEM_BASE_SELL, item.key, item.category, expire));
                player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 새 기준 판매가를 입력하세요. (취소: 취소)", NamedTextColor.GREEN));
            }
            case 12 -> {
                if (click == ClickType.LEFT) {
                    startEditSession(player, new EditSession(EditField.ITEM_MIN_BUY, item.key, item.category, expire));
                    player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 구매 하한가를 입력하세요. (취소: 취소)", NamedTextColor.AQUA));
                } else if (click == ClickType.RIGHT) {
                    startEditSession(player, new EditSession(EditField.ITEM_MAX_BUY, item.key, item.category, expire));
                    player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 구매 상한가를 입력하세요. (취소: 취소)", NamedTextColor.AQUA));
                }
            }
            case 13 -> {
                startEditSession(player, new EditSession(EditField.ITEM_VOLATILITY, item.key, item.category, expire));
                player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 변동폭(%)을 입력하세요. (예: 20 / 취소: 취소)", NamedTextColor.LIGHT_PURPLE));
            }
            case 14 -> {
                item.buyOnly = !item.buyOnly;
                if (!item.buyOnly && item.baseSell <= 0L) {
                    item.baseSell = Math.max(1L, item.baseBuy / 3);
                }
                if (!item.buyOnly && item.baseSell >= item.baseBuy) {
                    item.baseBuy = item.baseSell + 1L;
                }
                item.multiplier = 1.0;
                item.prevMultiplier = 1.0;
                recomputeItemPrices(item, true);
                saveItemToConfig(item);
                dataDirty = true;
                saveDataNow();
                renderEditItemDetail(holder);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
            }
            case 15 -> {
                startEditSession(player, new EditSession(EditField.ITEM_NAME, item.key, item.category, expire));
                player.sendMessage(Component.text("[편집] '" + item.displayName + "'의 새 한글 이름을 입력하세요. (취소: 취소)", NamedTextColor.WHITE));
            }
            case 16 -> {
                item.category = item.category.next();
                holder.category = item.category;
                saveItemToConfig(item);
                renderEditItemDetail(holder);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
            }
            case 26 -> {
                if (click == ClickType.SHIFT_RIGHT) {
                    shopItems.remove(item.key);
                    itemOrder.remove(item);
                    getConfig().set("items." + item.key, null);
                    saveConfig();
                    dataDirty = true;
                    saveDataNow();
                    player.sendMessage(Component.text("[편집] '" + item.displayName + "' 품목을 삭제했습니다.", NamedTextColor.YELLOW));
                    openEditHub(player, item.category, false, 0);
                }
            }
            default -> {
            }
        }
    }

    private void handleEditStockDetailClick(Player player, ShopGuiHolder holder, int slot, ClickType click) {
        if (!player.hasPermission("stockshop.admin")) {
            player.closeInventory();
            return;
        }
        StockEntry stock = stocks.get(holder.targetKey);
        if (slot == 18 || stock == null) {
            openEditHub(player, ShopCategory.FARM, true, 0);
            return;
        }

        long expire = System.currentTimeMillis() + EDIT_SESSION_TIMEOUT_MS;
        switch (slot) {
            case 11 -> {
                startEditSession(player, new EditSession(EditField.STOCK_BASE, stock.key, null, expire));
                player.sendMessage(Component.text("[편집] '" + stock.displayName + "'의 새 기준가를 입력하세요. (취소: 취소)", NamedTextColor.GOLD));
            }
            case 12 -> {
                if (click == ClickType.LEFT) {
                    startEditSession(player, new EditSession(EditField.STOCK_MIN, stock.key, null, expire));
                    player.sendMessage(Component.text("[편집] '" + stock.displayName + "'의 하한가를 입력하세요. (취소: 취소)", NamedTextColor.AQUA));
                } else if (click == ClickType.RIGHT) {
                    startEditSession(player, new EditSession(EditField.STOCK_MAX, stock.key, null, expire));
                    player.sendMessage(Component.text("[편집] '" + stock.displayName + "'의 상한가를 입력하세요. (취소: 취소)", NamedTextColor.AQUA));
                }
            }
            case 14 -> {
                startEditSession(player, new EditSession(EditField.STOCK_VOLATILITY, stock.key, null, expire));
                player.sendMessage(Component.text("[편집] '" + stock.displayName + "'의 변동폭(%)을 입력하세요. (예: 15 / 취소: 취소)", NamedTextColor.LIGHT_PURPLE));
            }
            case 15 -> {
                startEditSession(player, new EditSession(EditField.STOCK_NAME, stock.key, null, expire));
                player.sendMessage(Component.text("[편집] '" + stock.displayName + "'의 새 종목명을 입력하세요. (취소: 취소)", NamedTextColor.WHITE));
            }
            default -> {
            }
        }
    }

    private void startEditSession(Player player, EditSession session) {
        pendingEdits.put(player.getUniqueId(), session);
        player.closeInventory();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        EditSession session = pendingEdits.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (System.currentTimeMillis() > session.expiresAtMillis) {
            pendingEdits.remove(player.getUniqueId(), session);
            return;
        }

        event.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        Bukkit.getScheduler().runTask(this, () -> applyEditInput(player, session, text));
    }

    private void applyEditInput(Player player, EditSession session, String raw) {
        if (!pendingEdits.remove(player.getUniqueId(), session)) {
            return;
        }
        if (!player.isOnline() || !player.hasPermission("stockshop.admin")) {
            return;
        }
        if (raw.equalsIgnoreCase("cancel") || raw.equals("취소")) {
            player.sendMessage(Component.text("[편집] 입력을 취소했습니다.", NamedTextColor.GRAY));
            reopenAfterEdit(player, session);
            return;
        }

        try {
            switch (session.field) {
                case ADD_ITEM -> {
                    ItemStack hand = player.getInventory().getItemInMainHand();
                    if (hand.getType().isAir() || !hand.getType().isItem()) {
                        player.sendMessage(errorMsg("손에 추가할 아이템을 들고 다시 시도해 주세요!"));
                        openEditHub(player, session.category, false, 0);
                        return;
                    }
                    String baseKey = hand.getType().name().toLowerCase(Locale.ROOT);
                    String key = baseKey;
                    int suffix = 2;
                    while (shopItems.containsKey(key)) {
                        key = baseKey + "_" + suffix++;
                    }
                    ShopItem newItem = new ShopItem(
                            key, session.category, hand.getType(), raw,
                            30L, 10L, 15L, 60L, 0.18, false
                    );
                    newItem.history.add(30L);
                    shopItems.put(key, newItem);
                    itemOrder.add(newItem);
                    saveItemToConfig(newItem);
                    dataDirty = true;
                    saveDataNow();
                    player.sendMessage(Component.text("[편집] '" + raw + "' 품목이 추가되었습니다! 기본가(30/10원)를 원하는 대로 수정하세요.", NamedTextColor.GREEN));
                    openEditItemDetail(player, newItem);
                }
                case ITEM_BASE_BUY -> {
                    ShopItem item = requireItem(session.targetKey);
                    long val = parsePositiveLong(raw);
                    item.baseBuy = item.buyOnly ? val : Math.max(val, item.baseSell + 1L);
                    item.minBuy = Math.min(item.minBuy, item.baseBuy);
                    item.maxBuy = Math.max(item.maxBuy, item.baseBuy);
                    resetItemPrice(item);
                    player.sendMessage(savedMsg(item.displayName + " 기준 구매가 → " + formatMoney(item.baseBuy)));
                    openEditItemDetail(player, item);
                }
                case ITEM_BASE_SELL -> {
                    ShopItem item = requireItem(session.targetKey);
                    long val = parsePositiveLong(raw);
                    item.baseSell = val;
                    if (item.baseBuy <= item.baseSell) {
                        item.baseBuy = item.baseSell + 1L;
                        item.maxBuy = Math.max(item.maxBuy, item.baseBuy);
                    }
                    resetItemPrice(item);
                    player.sendMessage(savedMsg(item.displayName + " 기준 판매가 → " + formatMoney(item.baseSell)));
                    openEditItemDetail(player, item);
                }
                case ITEM_MIN_BUY -> {
                    ShopItem item = requireItem(session.targetKey);
                    long val = parsePositiveLong(raw);
                    item.minBuy = Math.min(val, item.baseBuy);
                    resetItemPrice(item);
                    player.sendMessage(savedMsg(item.displayName + " 하한가 → " + formatMoney(item.minBuy)));
                    openEditItemDetail(player, item);
                }
                case ITEM_MAX_BUY -> {
                    ShopItem item = requireItem(session.targetKey);
                    long val = parsePositiveLong(raw);
                    item.maxBuy = Math.max(val, item.baseBuy);
                    resetItemPrice(item);
                    player.sendMessage(savedMsg(item.displayName + " 상한가 → " + formatMoney(item.maxBuy)));
                    openEditItemDetail(player, item);
                }
                case ITEM_VOLATILITY -> {
                    ShopItem item = requireItem(session.targetKey);
                    double pct = clamp(Double.parseDouble(raw), 0.0, 80.0);
                    item.volatility = pct / 100.0;
                    saveItemToConfig(item);
                    player.sendMessage(savedMsg(item.displayName + " 변동폭 → ±" + Math.round(pct) + "%"));
                    openEditItemDetail(player, item);
                }
                case ITEM_NAME -> {
                    ShopItem item = requireItem(session.targetKey);
                    item.displayName = raw;
                    saveItemToConfig(item);
                    player.sendMessage(savedMsg("이름 변경 완료 → " + raw));
                    openEditItemDetail(player, item);
                }
                case STOCK_BASE -> {
                    StockEntry stk = requireStock(session.targetKey);
                    long val = parsePositiveLong(raw);
                    stk.basePrice = val;
                    stk.minPrice = Math.min(stk.minPrice, val);
                    stk.maxPrice = Math.max(stk.maxPrice, val);
                    stk.currentPrice = val;
                    stk.previousPrice = val;
                    saveStockToConfig(stk);
                    dataDirty = true;
                    saveDataNow();
                    player.sendMessage(savedMsg(stk.displayName + " 기준가 → " + formatMoney(val)));
                    openEditStockDetail(player, stk);
                }
                case STOCK_MIN -> {
                    StockEntry stk = requireStock(session.targetKey);
                    stk.minPrice = Math.min(parsePositiveLong(raw), stk.basePrice);
                    stk.currentPrice = clampLong(stk.currentPrice, stk.minPrice, stk.maxPrice);
                    saveStockToConfig(stk);
                    dataDirty = true;
                    saveDataNow();
                    player.sendMessage(savedMsg(stk.displayName + " 하한가 → " + formatMoney(stk.minPrice)));
                    openEditStockDetail(player, stk);
                }
                case STOCK_MAX -> {
                    StockEntry stk = requireStock(session.targetKey);
                    stk.maxPrice = Math.max(parsePositiveLong(raw), stk.basePrice);
                    stk.currentPrice = clampLong(stk.currentPrice, stk.minPrice, stk.maxPrice);
                    saveStockToConfig(stk);
                    dataDirty = true;
                    saveDataNow();
                    player.sendMessage(savedMsg(stk.displayName + " 상한가 → " + formatMoney(stk.maxPrice)));
                    openEditStockDetail(player, stk);
                }
                case STOCK_VOLATILITY -> {
                    StockEntry stk = requireStock(session.targetKey);
                    double pct = clamp(Double.parseDouble(raw), 0.0, 70.0);
                    stk.volatility = pct / 100.0;
                    saveStockToConfig(stk);
                    player.sendMessage(savedMsg(stk.displayName + " 변동폭 → ±" + Math.round(pct) + "%"));
                    openEditStockDetail(player, stk);
                }
                case STOCK_NAME -> {
                    StockEntry stk = requireStock(session.targetKey);
                    stk.displayName = raw;
                    saveStockToConfig(stk);
                    player.sendMessage(savedMsg("종목명 변경 완료 → " + raw));
                    openEditStockDetail(player, stk);
                }
            }
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.3f);
        } catch (IllegalArgumentException e) {
            player.sendMessage(errorMsg("올바른 숫자나 항목을 입력해 주세요! (입력값: " + raw + ")"));
            reopenAfterEdit(player, session);
        }
    }

    private void resetItemPrice(ShopItem item) {
        item.multiplier = 1.0;
        item.prevMultiplier = 1.0;
        recomputeItemPrices(item, true);
        saveItemToConfig(item);
        dataDirty = true;
        saveDataNow();
    }

    private void reopenAfterEdit(Player player, EditSession session) {
        if (session.field == EditField.ADD_ITEM) {
            openEditHub(player, session.category, false, 0);
        } else if (session.field.name().startsWith("STOCK_")) {
            StockEntry stk = stocks.get(session.targetKey);
            if (stk != null) openEditStockDetail(player, stk);
            else openEditHub(player, ShopCategory.FARM, true, 0);
        } else {
            ShopItem item = shopItems.get(session.targetKey);
            if (item != null) openEditItemDetail(player, item);
            else openEditHub(player, session.category != null ? session.category : ShopCategory.FARM, false, 0);
        }
    }

    private ShopItem requireItem(String key) {
        ShopItem item = shopItems.get(key);
        if (item == null) {
            throw new IllegalArgumentException("품목을 찾을 수 없음");
        }
        return item;
    }

    private StockEntry requireStock(String key) {
        StockEntry stock = stocks.get(key);
        if (stock == null) {
            throw new IllegalArgumentException("종목을 찾을 수 없음");
        }
        return stock;
    }

    private long parsePositiveLong(String raw) {
        String cleaned = raw.replace(",", "").replace("원", "").trim();
        long value = Long.parseLong(cleaned);
        if (value <= 0L) {
            throw new IllegalArgumentException("1 이상의 양수 필요");
        }
        return value;
    }

    // =========================================================================
    // 상점 & 주식 안전 거래 처리
    // =========================================================================

    private void handleBuyItem(Player player, ShopItem item, int requestedAmount) {
        long unitPrice = item.currentBuy;
        double balance = getBalance(player);
        if (balance < unitPrice) {
            player.sendMessage(errorMsg("잔고가 부족합니다! 필요: " + formatMoney(unitPrice)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        int space = countAvailableSpace(player, item.material);
        if (space <= 0) {
            player.sendMessage(errorMsg("인벤토리 공간이 부족합니다!"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        int maxAfford = (int) Math.min(Integer.MAX_VALUE, (long) Math.floor(balance / unitPrice));
        int amount = Math.min(requestedAmount, Math.min(space, maxAfford));
        if (amount <= 0) {
            return;
        }

        double totalCost = (double) unitPrice * amount;
        EconomyResult res = withdraw(player, totalCost);
        if (!res.success()) {
            player.sendMessage(errorMsg("결제 실패: " + res.errorMessage()));
            return;
        }

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(new ItemStack(item.material, amount));
        int leftoverCount = 0;
        for (ItemStack left : leftovers.values()) {
            leftoverCount += left.getAmount();
        }
        int bought = amount - leftoverCount;
        if (leftoverCount > 0) {
            deposit(player, (double) unitPrice * leftoverCount);
        }

        item.boughtToday += bought;
        dataDirty = true;

        player.sendMessage(Component.text("[구매] ", NamedTextColor.GOLD)
                .append(Component.text(item.displayName + " " + bought + "개", NamedTextColor.WHITE))
                .append(Component.text(" (" + formatMoney((double) unitPrice * bought) + " | 잔고: " + formatMoney(getBalance(player)) + ")", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
    }

    private void handleSellItem(Player player, ShopItem item, int requestedAmount) {
        if (item.buyOnly) {
            player.sendMessage(errorMsg(item.displayName + "은(는) 구매 전용 아이템입니다!"));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        int owned = countPlainItems(player, item.material);
        if (owned <= 0) {
            player.sendMessage(errorMsg("판매할 일반 " + item.displayName + " 아이템이 없습니다."));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        int target = Math.min(owned, requestedAmount);
        int sold = removePlainItems(player, item.material, target);
        if (sold <= 0) {
            return;
        }

        double earned = (double) item.currentSell * sold;
        EconomyResult res = deposit(player, earned);
        if (!res.success()) {
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(new ItemStack(item.material, sold));
            for (ItemStack drop : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
            player.sendMessage(errorMsg("입금 실패로 아이템을 반환했습니다: " + res.errorMessage()));
            return;
        }

        item.soldToday += sold;
        dataDirty = true;

        player.sendMessage(Component.text("[판매] ", NamedTextColor.GREEN)
                .append(Component.text(item.displayName + " " + sold + "개", NamedTextColor.WHITE))
                .append(Component.text(" (+" + formatMoney(earned) + " | 잔고: " + formatMoney(getBalance(player)) + ")", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 0.95f);
    }

    private void handleSellAllInCategory(Player player, ShopCategory category) {
        long totalCount = 0L;
        double totalEarned = 0.0;
        List<ItemStack> rollback = new ArrayList<>();

        for (ShopItem item : getItemsByCategory(category)) {
            if (item.buyOnly) {
                continue;
            }
            int owned = countPlainItems(player, item.material);
            if (owned <= 0) {
                continue;
            }
            int removed = removePlainItems(player, item.material, owned);
            if (removed > 0) {
                rollback.add(new ItemStack(item.material, removed));
                totalCount += removed;
                totalEarned += (double) item.currentSell * removed;
                item.soldToday += removed;
            }
        }

        if (totalCount <= 0L) {
            player.sendMessage(errorMsg("이 카테고리에서 일괄 판매할 일반 아이템이 없습니다."));
            return;
        }

        EconomyResult res = deposit(player, totalEarned);
        if (!res.success()) {
            for (ItemStack stack : rollback) {
                Map<Integer, ItemStack> overflow = player.getInventory().addItem(stack);
                for (ItemStack drop : overflow.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), drop);
                }
            }
            player.sendMessage(errorMsg("일괄 입금 실패로 아이템을 모두 반환했습니다: " + res.errorMessage()));
            return;
        }

        dataDirty = true;
        player.sendMessage(Component.text("[일괄 판매] ", NamedTextColor.GREEN)
                .append(Component.text(category.label + " 품목 총 " + formatNumber(totalCount) + "개", NamedTextColor.WHITE))
                .append(Component.text(" → +" + formatMoney(totalEarned), NamedTextColor.GREEN))
                .append(Component.text(" (잔고: " + formatMoney(getBalance(player)) + ")", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.4f);
    }

    private void handleBuyStock(Player player, StockEntry stock, int requestedShares) {
        String lockReason = getStockBuyLockReason();
        if (lockReason != null) {
            player.sendMessage(errorMsg(lockReason));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        UUID uuid = player.getUniqueId();
        StockHolding holding = getHolding(uuid, stock.key);
        int currentShares = holding != null ? holding.shares : 0;

        int capRoom = (maxSharesPerStock > 0) ? Math.max(0, maxSharesPerStock - currentShares) : Integer.MAX_VALUE;
        if (capRoom <= 0) {
            player.sendMessage(errorMsg("이 종목의 최대 보유 한도(" + maxSharesPerStock + "주)에 도달했습니다."));
            return;
        }

        double balance = getBalance(player);
        int maxAfford = (int) Math.min(Integer.MAX_VALUE, (long) Math.floor(balance / stock.currentPrice));
        int buyShares = Math.min(requestedShares, Math.min(capRoom, maxAfford));
        if (buyShares <= 0) {
            player.sendMessage(errorMsg("잔고가 부족합니다! 1주 가격: " + formatMoney(stock.currentPrice)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        double cost = (double) stock.currentPrice * buyShares;
        EconomyResult res = withdraw(player, cost);
        if (!res.success()) {
            player.sendMessage(errorMsg("매수 결제 실패: " + res.errorMessage()));
            return;
        }

        int newShares = currentShares + buyShares;
        double oldCost = holding != null ? (holding.shares * holding.avgPrice) : 0.0;
        double newAvg = (oldCost + cost) / newShares;

        portfolios.computeIfAbsent(uuid, ignored -> new HashMap<>())
                .put(stock.key, new StockHolding(newShares, newAvg));
        stock.boughtToday += buyShares;
        dataDirty = true;

        player.sendMessage(Component.text("[주식 매수] ", NamedTextColor.RED)
                .append(Component.text(stock.displayName + " " + buyShares + "주", NamedTextColor.WHITE))
                .append(Component.text(" (" + formatMoney(cost) + " | 보유: " + newShares + "주)", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.25f);
    }

    private void handleSellStock(Player player, StockEntry stock, int requestedShares) {
        UUID uuid = player.getUniqueId();
        Map<String, StockHolding> userMap = portfolios.get(uuid);
        StockHolding holding = (userMap != null) ? userMap.get(stock.key) : null;
        if (holding == null || holding.shares <= 0) {
            player.sendMessage(errorMsg("보유 중인 " + stock.displayName + " 주식이 없습니다."));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        int sellShares = Math.min(holding.shares, requestedShares);
        double gross = (double) stock.currentPrice * sellShares;
        double net = Math.max(0.0, gross * (1.0 - stockSellFeeRate));

        int prevShares = holding.shares;
        double prevAvg = holding.avgPrice;
        int remain = prevShares - sellShares;
        if (remain <= 0) {
            userMap.remove(stock.key);
        } else {
            userMap.put(stock.key, new StockHolding(remain, prevAvg));
        }

        EconomyResult res = deposit(player, net);
        if (!res.success()) {
            userMap.put(stock.key, new StockHolding(prevShares, prevAvg));
            player.sendMessage(errorMsg("매도 대금 입금 실패로 거래를 취소했습니다: " + res.errorMessage()));
            return;
        }

        stock.soldToday += sellShares;
        dataDirty = true;

        player.sendMessage(Component.text("[주식 매도] ", NamedTextColor.AQUA)
                .append(Component.text(stock.displayName + " " + sellShares + "주", NamedTextColor.WHITE))
                .append(Component.text(" (+" + formatMoney(net) + ", 거래세 " + formatFeePercent(stockSellFeeRate) + " 제외)", NamedTextColor.GRAY)));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 0.9f);
    }

    private StockHolding getHolding(UUID uuid, String stockKey) {
        Map<String, StockHolding> map = portfolios.get(uuid);
        return map != null ? map.get(stockKey) : null;
    }

    private double calculatePortfolioValue(UUID uuid) {
        Map<String, StockHolding> map = portfolios.get(uuid);
        if (map == null) {
            return 0.0;
        }
        double sum = 0.0;
        for (Map.Entry<String, StockHolding> e : map.entrySet()) {
            StockEntry stk = stocks.get(e.getKey());
            if (stk != null && e.getValue().shares > 0) {
                sum += e.getValue().shares * (double) stk.currentPrice;
            }
        }
        return sum;
    }

    // =========================================================================
    // 일반 접속/종료 이벤트
    // =========================================================================

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (usingVault) {
            return;
        }
        UUID uuid = event.getPlayer().getUniqueId();
        if (!internalBalances.containsKey(uuid)) {
            internalBalances.put(uuid, internalStartingBalance);
            dataDirty = true;
            event.getPlayer().sendMessage(Component.text("[상점] 자체 화폐 정착금 " + formatMoney(internalStartingBalance) + " 지급!", NamedTextColor.GOLD));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        pendingEdits.remove(event.getPlayer().getUniqueId());
    }

    // =========================================================================
    // 인벤토리 유틸리티 (일반 아이템만 엄격 비교)
    // =========================================================================

    private int countAvailableSpace(Player player, Material material) {
        ItemStack sample = new ItemStack(material);
        int maxStack = material.getMaxStackSize();
        int space = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.getType().isAir()) {
                space += maxStack;
            } else if (slot.isSimilar(sample)) {
                space += Math.max(0, maxStack - slot.getAmount());
            }
        }
        return space;
    }

    private int countPlainItems(Player player, Material material) {
        ItemStack sample = new ItemStack(material);
        int total = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot != null && slot.isSimilar(sample)) {
                total += slot.getAmount();
            }
        }
        return total;
    }

    private int removePlainItems(Player player, Material material, int amountToRemove) {
        ItemStack sample = new ItemStack(material);
        ItemStack[] storage = player.getInventory().getStorageContents();
        int remaining = amountToRemove;
        for (int i = 0; i < storage.length && remaining > 0; i++) {
            ItemStack slot = storage[i];
            if (slot != null && slot.isSimilar(sample)) {
                int take = Math.min(remaining, slot.getAmount());
                if (take >= slot.getAmount()) {
                    storage[i] = null;
                } else {
                    slot.setAmount(slot.getAmount() - take);
                }
                remaining -= take;
            }
        }
        player.getInventory().setStorageContents(storage);
        return amountToRemove - remaining;
    }

    // =========================================================================
    // 명령어 처리 (/상점, /시세, /상점편집, /상점npc)
    // =========================================================================

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "shop" -> handleShopCmd(sender);
            case "market" -> handleMarketCmd(sender);
            case "shopedit" -> handleEditCmd(sender);
            case "shopnpc" -> handleNpcCmd(sender, args);
            default -> false;
        };
    }

    private boolean handleShopCmd(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("게임 내 플레이어만 상점을 열 수 있습니다."));
            return true;
        }
        if (!allowUserCommand) {
            player.sendMessage(Component.text("[상점] ", NamedTextColor.GOLD)
                    .append(Component.text("마을의 상점 주인 NPC를 우클릭하여 이용해 주세요!", NamedTextColor.YELLOW)));
            if (player.hasPermission("stockshop.admin")) {
                player.sendMessage(Component.text("  (OP 안내: /상점npc 소환 또는 config.yml의 npc.allow-user-command: true)", NamedTextColor.GRAY));
            }
            return true;
        }
        openMainHub(player);
        return true;
    }

    private boolean handleMarketCmd(CommandSender sender) {
        World world = getReferenceWorld();
        long dayNum = world != null ? Math.floorDiv(world.getFullTime(), TICKS_PER_DAY) + 1L : 1L;
        String clock = world != null ? formatMinecraftClock(world.getTime()) : "??:??";
        String remain = world != null ? formatTimeUntilSix(world.getTime()) : "알 수 없음";
        NewsEvent news = getCurrentNews();

        sender.sendMessage(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        sender.sendMessage(Component.text("[시장 요약] ", NamedTextColor.GOLD, TextDecoration.BOLD)
                .append(Component.text(dayNum + "일차 " + clock + "  |  다음 06:00 변동: 약 " + remain, NamedTextColor.WHITE)
                        .decoration(TextDecoration.BOLD, false)));
        sender.sendMessage(Component.text("  오늘의 속보: ", NamedTextColor.GRAY)
                .append(Component.text(news != null ? news.headline : "평온한 장세입니다.", NamedTextColor.YELLOW)));

        List<ShopItem> up = getTopMovers(true, 3);
        List<ShopItem> down = getTopMovers(false, 3);
        if (!up.isEmpty()) {
            Component line = Component.text("  급등 TOP3: ", NamedTextColor.GRAY);
            for (int i = 0; i < up.size(); i++) {
                if (i > 0) line = line.append(Component.text(" · ", NamedTextColor.DARK_GRAY));
                line = line.append(Component.text(up.get(i).displayName + " " + formatPercent(up.get(i).getChangePercent()), up.get(i).getChangeColor()));
            }
            sender.sendMessage(line);
        }
        if (!down.isEmpty()) {
            Component line = Component.text("  급락 TOP3: ", NamedTextColor.GRAY);
            for (int i = 0; i < down.size(); i++) {
                if (i > 0) line = line.append(Component.text(" · ", NamedTextColor.DARK_GRAY));
                line = line.append(Component.text(down.get(i).displayName + " " + formatPercent(down.get(i).getChangePercent()), down.get(i).getChangeColor()));
            }
            sender.sendMessage(line);
        }
        sender.sendMessage(Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━", NamedTextColor.DARK_GRAY));
        return true;
    }

    private boolean handleEditCmd(CommandSender sender) {
        if (!sender.hasPermission("stockshop.admin")) {
            sender.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("게임 내 플레이어만 편집 GUI를 열 수 있습니다."));
            return true;
        }
        openEditHub(player, ShopCategory.FARM, false, 0);
        return true;
    }

    private boolean handleNpcCmd(CommandSender sender, String[] args) {
        if (!sender.hasPermission("stockshop.admin")) {
            sender.sendMessage(errorMsg("OP 전용 명령어입니다."));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(errorMsg("게임 내 플레이어만 NPC를 소환·제거할 수 있습니다."));
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(errorMsg("사용법: /상점npc <소환|제거>"));
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "spawn", "소환" -> spawnShopNpc(player);
            case "remove", "제거" -> removeLookedShopNpc(player);
            default -> player.sendMessage(errorMsg("사용법: /상점npc <소환|제거>"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("shopnpc") && args.length == 1 && sender.hasPermission("stockshop.admin")) {
            String p = args[0].toLowerCase(Locale.ROOT);
            return List.of("소환", "제거").stream().filter(s -> s.startsWith(p)).toList();
        }
        return List.of();
    }

    // =========================================================================
    // 공통 포맷 · GUI 도우미
    // =========================================================================

    private List<ShopItem> getItemsByCategory(ShopCategory category) {
        return itemOrder.stream().filter(i -> i.category == category).toList();
    }

    private void fillBackground(Inventory inv, Material mat) {
        ItemStack pane = simpleIcon(mat, Component.text(" "), List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
    }

    private void fillRow(Inventory inv, int row, Material mat) {
        ItemStack pane = simpleIcon(mat, Component.text(" "), List.of());
        int start = row * 9;
        for (int i = start; i < start + 9 && i < inv.getSize(); i++) {
            inv.setItem(i, pane);
        }
    }

    private ItemStack simpleIcon(Material material, Component name, List<Component> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            if (!lore.isEmpty()) {
                meta.lore(lore);
            }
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

    private Component savedMsg(String msg) {
        return Component.text("[저장 완료] " + msg, NamedTextColor.GREEN);
    }

    private String formatNumber(long value) {
        return String.format(Locale.KOREA, "%,d", value);
    }

    private String formatMoney(double value) {
        if (usingVault && useVaultFormat) {
            return VaultEconomyBridge.format(value);
        }
        return formatNumber(Math.round(value)) + currencyUnit;
    }

    private String formatSignedMoney(long value) {
        if (value > 0L) return "+" + formatMoney(value);
        if (value < 0L) return "-" + formatMoney(Math.abs(value));
        return formatMoney(0L);
    }

    private String formatPercent(double pct) {
        if (Math.abs(pct) < 0.05) return "0.0%";
        return String.format(Locale.ROOT, "%+.1f%%", pct);
    }

    private String formatFeePercent(double rate) {
        return String.format(Locale.ROOT, "%.1f%%", rate * 100.0);
    }

    private String formatMinecraftClock(long rawTime) {
        long timeOfDay = Math.floorMod(rawTime, TICKS_PER_DAY);
        long totalMinutes = ((timeOfDay + 6_000L) % TICKS_PER_DAY) * 60L / 1_000L;
        return String.format(Locale.ROOT, "%02d:%02d", totalMinutes / 60L, totalMinutes % 60L);
    }

    private String formatTimeUntilSix(long rawTime) {
        long timeOfDay = Math.floorMod(rawTime, TICKS_PER_DAY);
        long ticksLeft = (timeOfDay == 0L) ? TICKS_PER_DAY : (TICKS_PER_DAY - timeOfDay);
        long realSec = ticksLeft / 20L;
        return String.format(Locale.ROOT, "%d분 %02d초", realSec / 60L, realSec % 60L);
    }

    private double randomDouble(ThreadLocalRandom random, double min, double max) {
        return max <= min ? min : random.nextDouble(min, max);
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private long clampLong(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    // =========================================================================
    // 내부 데이터 모델 & 열거형
    // =========================================================================

    private enum ShopCategory {
        FARM("농사", "작물 · 벌집 조각", Material.WHEAT, NamedTextColor.GREEN),
        LIVESTOCK("축산", "달걀 · 육류 · 토끼 발", Material.EGG, NamedTextColor.YELLOW),
        MINERAL("광물", "주괴 · 다이아 · 에메랄드", Material.DIAMOND, NamedTextColor.AQUA),
        LOOT("전리품", "사냥 · 네더 · 엔드 전리품", Material.BLAZE_ROD, NamedTextColor.LIGHT_PURPLE),
        BLOCK("블럭", "건축 자재 · 흑요석", Material.OAK_LOG, NamedTextColor.GOLD),
        SPECIAL("특별 진열", "초 하이엔드 구매 전용", Material.ELYTRA, NamedTextColor.RED);

        final String label;
        final String description;
        final Material icon;
        final NamedTextColor color;

        ShopCategory(String label, String description, Material icon, NamedTextColor color) {
            this.label = label;
            this.description = description;
            this.icon = icon;
            this.color = color;
        }

        ShopCategory next() {
            ShopCategory[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        static ShopCategory fromName(String raw) {
            if (raw == null) return null;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        static ShopCategory fromNameOrDefault(String raw, ShopCategory fallback) {
            ShopCategory parsed = fromName(raw);
            return parsed != null ? parsed : fallback;
        }
    }

    private enum StockRegion {
        KR("KR · 한국"),
        US("US · 미국");

        final String label;

        StockRegion(String label) {
            this.label = label;
        }

        static StockRegion fromName(String raw) {
            if ("US".equalsIgnoreCase(raw)) return US;
            return KR;
        }
    }

    private enum StockTheme {
        SEMICONDUCTOR("반도체"),
        MOBILITY("모빌리티"),
        DEFENSE_ENERGY("방산·에너지"),
        BIO("바이오"),
        FINANCE("금융");

        final String label;

        StockTheme(String label) {
            this.label = label;
        }

        static StockTheme fromName(String raw) {
            if (raw == null) return null;
            try {
                return valueOf(raw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        static StockTheme fromNameOrDefault(String raw, StockTheme fallback) {
            StockTheme parsed = fromName(raw);
            return parsed != null ? parsed : fallback;
        }
    }

    private enum GuiType {
        MAIN_HUB,
        CATEGORY,
        STOCKS,
        EDIT_ITEM_LIST,
        EDIT_STOCK_LIST,
        EDIT_ITEM_DETAIL,
        EDIT_STOCK_DETAIL
    }

    private enum EditField {
        ADD_ITEM,
        ITEM_BASE_BUY,
        ITEM_BASE_SELL,
        ITEM_MIN_BUY,
        ITEM_MAX_BUY,
        ITEM_VOLATILITY,
        ITEM_NAME,
        STOCK_BASE,
        STOCK_MIN,
        STOCK_MAX,
        STOCK_VOLATILITY,
        STOCK_NAME
    }

    private record EditSession(EditField field, String targetKey, ShopCategory category, long expiresAtMillis) {
    }

    private record StockHolding(int shares, double avgPrice) {
    }

    private static final class ShopItem {
        final String key;
        ShopCategory category;
        final Material material;
        String displayName;
        long baseBuy;
        long baseSell;
        long minBuy;
        long maxBuy;
        double volatility;
        boolean buyOnly;

        double multiplier = 1.0;
        double prevMultiplier = 1.0;
        long currentBuy;
        long currentSell;
        long previousBuy;
        long previousSell;
        long boughtToday = 0L;
        long soldToday = 0L;
        long boughtYesterday = 0L;
        long soldYesterday = 0L;
        boolean lastNewsAffected = false;
        final List<Long> history = new ArrayList<>();

        ShopItem(String key, ShopCategory category, Material material, String displayName,
                 long baseBuy, long baseSell, long minBuy, long maxBuy, double volatility, boolean buyOnly) {
            this.key = key;
            this.category = category;
            this.material = material;
            this.displayName = displayName;
            this.baseBuy = baseBuy;
            this.baseSell = baseSell;
            this.minBuy = minBuy;
            this.maxBuy = maxBuy;
            this.volatility = volatility;
            this.buyOnly = buyOnly;
            this.currentBuy = baseBuy;
            this.currentSell = buyOnly ? 0L : baseSell;
            this.previousBuy = baseBuy;
            this.previousSell = buyOnly ? 0L : baseSell;
        }

        double getMinMultiplier() {
            return Math.max(0.05, minBuy / (double) Math.max(1L, baseBuy));
        }

        double getMaxMultiplier() {
            return Math.max(getMinMultiplier(), maxBuy / (double) Math.max(1L, baseBuy));
        }

        double getChangePercent() {
            if (prevMultiplier <= 0.0) return 0.0;
            return ((multiplier - prevMultiplier) / prevMultiplier) * 100.0;
        }

        NamedTextColor getChangeColor() {
            double pct = getChangePercent();
            if (pct > 0.05) return NamedTextColor.RED;
            if (pct < -0.05) return NamedTextColor.AQUA;
            return NamedTextColor.GRAY;
        }
    }

    private static final class StockEntry {
        final String key;
        final StockRegion region;
        final StockTheme theme;
        String displayName;
        final Material icon;
        long basePrice;
        long minPrice;
        long maxPrice;
        double volatility;

        long currentPrice;
        long previousPrice;
        long boughtToday = 0L;
        long soldToday = 0L;
        long boughtYesterday = 0L;
        long soldYesterday = 0L;
        boolean lastNewsAffected = false;
        final List<Long> history = new ArrayList<>();

        StockEntry(String key, StockRegion region, StockTheme theme, String displayName,
                   Material icon, long basePrice, long minPrice, long maxPrice, double volatility) {
            this.key = key;
            this.region = region;
            this.theme = theme;
            this.displayName = displayName;
            this.icon = icon;
            this.basePrice = basePrice;
            this.minPrice = minPrice;
            this.maxPrice = maxPrice;
            this.volatility = volatility;
            this.currentPrice = basePrice;
            this.previousPrice = basePrice;
        }

        double getChangePercent() {
            if (previousPrice <= 0L) return 0.0;
            return ((currentPrice - previousPrice) / (double) previousPrice) * 100.0;
        }

        NamedTextColor getChangeColor() {
            if (currentPrice > previousPrice) return NamedTextColor.RED;
            if (currentPrice < previousPrice) return NamedTextColor.AQUA;
            return NamedTextColor.GRAY;
        }
    }

    private static final class NewsEvent {
        final String key;
        final String title;
        final String headline;
        final String rumor;
        final Map<ShopCategory, Double> categoryBonuses;
        final Map<String, Double> itemBonuses;
        final Map<StockTheme, Double> themeBonuses;
        final Map<StockRegion, Double> regionBonuses;
        final Map<String, Double> stockBonuses;
        final double allStocksBonus;
        final Set<String> seasons;

        NewsEvent(String key, String title, String headline, String rumor,
                  Map<ShopCategory, Double> categoryBonuses,
                  Map<String, Double> itemBonuses,
                  Map<StockTheme, Double> themeBonuses,
                  Map<StockRegion, Double> regionBonuses,
                  Map<String, Double> stockBonuses,
                  double allStocksBonus,
                  Set<String> seasons) {
            this.key = key;
            this.title = title;
            this.headline = headline;
            this.rumor = rumor;
            this.categoryBonuses = categoryBonuses;
            this.itemBonuses = itemBonuses;
            this.themeBonuses = themeBonuses;
            this.regionBonuses = regionBonuses;
            this.stockBonuses = stockBonuses;
            this.allStocksBonus = allStocksBonus;
            this.seasons = seasons;
        }

        double getItemBonus(ShopItem item) {
            return categoryBonuses.getOrDefault(item.category, 0.0)
                    + itemBonuses.getOrDefault(item.key, 0.0);
        }

        double getStockBonus(StockEntry stock) {
            return allStocksBonus
                    + regionBonuses.getOrDefault(stock.region, 0.0)
                    + themeBonuses.getOrDefault(stock.theme, 0.0)
                    + stockBonuses.getOrDefault(stock.key, 0.0);
        }
    }

    private static final class ShopGuiHolder implements InventoryHolder {
        final GuiType type;
        ShopCategory category;
        final String targetKey;
        int page;
        private Inventory inventory;

        ShopGuiHolder(GuiType type, ShopCategory category, String targetKey, int page) {
            this.type = type;
            this.category = category;
            this.targetKey = targetKey;
            this.page = page;
        }

        void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
