package dev.cpvpbot;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class CpvpBotPlugin extends JavaPlugin implements Listener, TabExecutor {
    final Map<UUID, Session> byOwner = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Session> byBot = new java.util.concurrent.ConcurrentHashMap<>();
    final Set<UUID> botCrystals = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Map<UUID, Long> cooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Difficulty> diffs = new LinkedHashMap<>();
    private YamlConfiguration messages;
    private File cooldownFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "messages.yml").exists()) saveResource("messages.yml", false);
        cooldownFile = new File(getDataFolder(), "cooldowns.yml");
        loadAll();
        loadCooldowns();
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand c = getCommand("cpvpbot");
        if (c != null) {
            c.setExecutor(this);
            c.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        for (Session s : new ArrayList<>(byOwner.values())) end(s, null);
        saveCooldowns();
    }

    private void loadAll() {
        reloadConfig();
        messages = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml"));
        diffs.clear();
        var sec = getConfig().getConfigurationSection("difficulties");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                var s = sec.getConfigurationSection(k);
                if (s != null) diffs.put(k, new Difficulty(k, s));
            }
        }
    }

    private void loadCooldowns() {
        if (!cooldownFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(cooldownFile);
        long now = System.currentTimeMillis();
        for (String k : y.getKeys(false)) {
            long exp = y.getLong(k);
            if (exp > now) {
                try {
                    cooldowns.put(UUID.fromString(k), exp);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private void saveCooldowns() {
        YamlConfiguration y = new YamlConfiguration();
        long now = System.currentTimeMillis();
        cooldowns.forEach((k, v) -> {
            if (v > now) y.set(k.toString(), v);
        });
        try {
            y.save(cooldownFile);
        } catch (IOException e) {
            getLogger().warning("cooldowns.yml kaydedilemedi: " + e.getMessage());
        }
    }

    void debug(String m) {
        if (getConfig().getBoolean("debug", false)) getLogger().info("[debug] " + m);
    }

    // ---------------------------------------------------------------- mesaj

    void msg(CommandSender to, String key, String... kv) {
        Map<String, String> ph = new HashMap<>();
        ph.put("prefix", messages.getString("prefix", ""));
        for (int i = 0; i + 1 < kv.length; i += 2) ph.put(kv[i], kv[i + 1]);
        List<String> lines = messages.isList(key)
                ? messages.getStringList(key)
                : List.of(messages.getString(key, "<red>messages.yml eksik anahtar: " + key));
        for (String l : lines) {
            if (!l.isEmpty()) to.sendMessage(Text.parse(l, ph));
        }
    }

    // ---------------------------------------------------------------- komut

    private Difficulty find(String in) {
        String a = in.toLowerCase();
        for (Difficulty d : diffs.values()) if (d.aliases.contains(a)) return d;
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            msg(sender, "usage");
            return true;
        }
        String a = args[0].toLowerCase();
        if (a.equals("reload")) {
            if (!sender.hasPermission("cpvpbot.admin")) {
                msg(sender, "no-permission");
                return true;
            }
            loadAll();
            msg(sender, "reload");
            return true;
        }
        if (!(sender instanceof Player p)) {
            msg(sender, "only-player");
            return true;
        }
        if (a.equals("remove") || a.equals("sil") || a.equals("kaldir") || a.equals("kaldır")) {
            Session s = byOwner.get(p.getUniqueId());
            if (s == null) msg(p, "no-active-bot");
            else end(s, "removed");
            return true;
        }
        Difficulty d = find(a);
        if (d == null) {
            msg(p, "unknown-difficulty", "input", args[0]);
            return true;
        }
        summon(p, d);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length != 1) return out;
        String pre = args[0].toLowerCase();
        List<String> all = new ArrayList<>();
        for (Difficulty d : diffs.values()) all.add(d.aliases.get(0));
        all.add("remove");
        if (sender.hasPermission("cpvpbot.admin")) all.add("reload");
        for (String s : all) if (s.startsWith(pre)) out.add(s);
        return out;
    }

    private static String fmt(long ms) {
        long s = (ms + 999) / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private void summon(Player p, Difficulty d) {
        if (!p.hasPermission("cpvpbot.use")) {
            msg(p, "no-permission");
            return;
        }
        if (byOwner.containsKey(p.getUniqueId())) {
            msg(p, "already-active");
            return;
        }
        World w = p.getWorld();
        for (String bw : getConfig().getStringList("blocked-worlds")) {
            if (bw.equalsIgnoreCase(w.getName())) {
                msg(p, "blocked-world");
                return;
            }
        }
        int r = getConfig().getInt("spawn-block-radius", 100);
        if (r > 0) {
            Location sp = w.getSpawnLocation(), pl = p.getLocation();
            if (Math.hypot(pl.getX() - sp.getX(), pl.getZ() - sp.getZ()) < r) {
                msg(p, "blocked-spawn");
                return;
            }
        }
        if (!p.hasPermission("cpvpbot.bypass")) {
            long left = cooldowns.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
            if (left > 0) {
                msg(p, "cooldown", "time", fmt(left));
                return;
            }
        }
        Location spot = Session.findSpawn(this, p);
        if (spot == null) {
            msg(p, "no-space");
            return;
        }
        Session s;
        try {
            s = new Session(this, p, d, spot);
        } catch (Exception ex) {
            getLogger().warning("Bot oluşturulamadı: " + ex);
            msg(p, "error");
            return;
        }
        byOwner.put(p.getUniqueId(), s);
        byBot.put(s.bot.getUniqueId(), s);
        cooldowns.put(p.getUniqueId(), System.currentTimeMillis() + getConfig().getLong("cooldown-seconds", 600) * 1000L);
        msg(p, "summoned", "difficulty", d.display);
        if (getConfig().getBoolean("player-kit.enabled", false)) {
            for (String c : getConfig().getStringList("player-kit.commands")) {
                String cmdLine = c.replace("{player}", p.getName());
                Bukkit.getGlobalRegionScheduler().execute(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmdLine));
            }
        }
    }

    /** Oturumu bitirir. msgKey != null ise oyuncuya mesaj gönderir. */
    void end(Session s, String msgKey) {
        byOwner.remove(s.owner.getUniqueId());
        byBot.remove(s.bot.getUniqueId());
        s.stop();
        if (msgKey != null && s.owner.isOnline()) msg(s.owner, msgKey, "difficulty", s.diff.display);
    }

    // ---------------------------------------------------------------- olaylar

    private static Player shooter(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    private static boolean isExplosion(EntityDamageEvent e) {
        return e.getCause() == DamageCause.BLOCK_EXPLOSION || e.getCause() == DamageCause.ENTITY_EXPLOSION;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent ev) {
        Session s = byBot.get(ev.getEntity().getUniqueId());
        long now = System.currentTimeMillis();
        if (s != null) {
            // Başkasının botuna vurulamaz
            if (ev instanceof EntityDamageByEntityEvent by) {
                Player p = shooter(by.getDamager());
                if (p != null && p != s.owner) {
                    ev.setCancelled(true);
                    msg(p, "other-player-hit");
                    return;
                }
            }
            // Botun kendi patlamalarından az hasar
            if (isExplosion(ev) && now - s.lastDetonate < 250) {
                ev.setDamage(ev.getDamage() * getConfig().getDouble("bot.self-explosion-multiplier", 0.3));
            }
            // Totem
            if (s.totems > 0 && ev.getFinalDamage() >= s.bot.getHealth() + s.bot.getAbsorptionAmount()) {
                ev.setCancelled(true);
                s.popTotem();
            }
            return;
        }
        Session o = byOwner.get(ev.getEntity().getUniqueId());
        if (o != null && isExplosion(ev) && now - o.lastDetonate < 250) {
            ev.setDamage(ev.getDamage() * o.diff.damageMultiplier);
        }
    }

    /** Bot hasar alınca savaş başlar. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent ev) {
        Session s = byBot.get(ev.getEntity().getUniqueId());
        if (s == null || s.active) return;
        Entity d = ev.getDamager();
        boolean ownerHit = shooter(d) == s.owner;
        boolean foreignCrystal = d instanceof EnderCrystal c && !botCrystals.contains(c.getUniqueId());
        if (ownerHit || foreignCrystal) s.activate();
    }

    @EventHandler
    public void onBotDeath(EntityDeathEvent ev) {
        Session s = byBot.get(ev.getEntity().getUniqueId());
        if (s == null) return;
        ev.getDrops().clear();
        ev.setDroppedExp(0);
        end(s, "bot-defeated");
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent ev) {
        Session s = byOwner.get(ev.getEntity().getUniqueId());
        if (s != null) end(s, "bot-won");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent ev) {
        Session s = byOwner.get(ev.getPlayer().getUniqueId());
        if (s != null) end(s, null);
    }

    /** Oyuncu botun kristalini kırarsa haritayı bozmasın. */
    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent ev) {
        if (botCrystals.contains(ev.getEntity().getUniqueId()) && !getConfig().getBoolean("bot.block-damage", false)) {
            ev.blockList().clear();
        }
    }
}
