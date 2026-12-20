package dev.cpvpbot;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Bir oyuncu ile bir bot arasındaki savaş oturumu. */
public final class Session {
    final CpvpBotPlugin plugin;
    final Player owner;
    final Difficulty diff;
    final LivingEntity bot;

    volatile boolean active, ended;
    volatile int totems, gapples;
    volatile long lastDetonate;
    private volatile Location ownerLoc;

    private int tick, nextMelee, nextExplosive, nextEat, strafeUntil, strafeDir = 1;
    private final double maxDist;
    private ScheduledTask botTask, ownerTask;
    private final List<Runnable> cleanups = new java.util.concurrent.CopyOnWriteArrayList<>();

    Session(CpvpBotPlugin plugin, Player owner, Difficulty diff, Location spot) {
        this.plugin = plugin;
        this.owner = owner;
        this.diff = diff;
        this.totems = diff.totems;
        this.gapples = diff.gapples;
        this.maxDist = plugin.getConfig().getDouble("bot.max-distance", 30);

        EntityType type;
        try {
            type = EntityType.valueOf(plugin.getConfig().getString("bot.entity-type", "MANNEQUIN").toUpperCase());
        } catch (IllegalArgumentException ex) {
            type = EntityType.ZOMBIE; // eski sürüm / geçersiz tür
        }
        World w = spot.getWorld();
        Entity ent = w.spawnEntity(spot, type);
        if (!(ent instanceof LivingEntity le)) {
            ent.remove();
            throw new IllegalStateException("bot.entity-type bir LivingEntity olmalı: " + type);
        }
        bot = le;
        setup();
        equip();
        // Folia: bot kendi bölgesinde, oyuncu kendi bölgesinde çalışır; konum önbellekten okunur
        ownerLoc = owner.getLocation();
        ownerTask = owner.getScheduler().runAtFixedRate(plugin, t -> ownerLoc = owner.getLocation(), null, 1L, 2L);
        botTask = bot.getScheduler().runAtFixedRate(plugin, t -> {
            try {
                tick();
            } catch (Throwable e) {
                plugin.getLogger().severe("Bot tick hatası: " + e);
                e.printStackTrace();
            }
        }, null, 2L, 2L);
    }

    /** Oyuncunun önünde güvenli bir doğma noktası bulur. */
    static Location findSpawn(CpvpBotPlugin pl, Player p) {
        Location o = p.getLocation();
        Vector dir = o.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(1, 0, 0);
        dir.normalize();
        double dist = pl.getConfig().getDouble("bot.spawn-distance", 6);
        for (double d = dist; d >= 2; d -= 1) {
            Location b = o.clone().add(dir.clone().multiply(d));
            for (int dy : new int[]{0, 1, -1, 2, -2, 3, -3}) {
                Block f = o.getWorld().getBlockAt(b.getBlockX(), o.getBlockY() + dy, b.getBlockZ());
                if (f.getRelative(0, -1, 0).getType().isSolid() && f.isPassable() && !f.isLiquid()
                        && f.getRelative(0, 1, 0).isPassable() && !f.getRelative(0, 1, 0).isLiquid()) {
                    Location spot = f.getLocation().add(0.5, 0, 0.5);
                    spot.setDirection(o.toVector().subtract(spot.toVector()));
                    return spot;
                }
            }
        }
        return null;
    }

    private void setup() {
        Map<String, String> ph = Map.of("difficulty", diff.display);
        bot.customName(Text.parse(plugin.getConfig().getString("bot.name-tag", "CPVP BOT"), ph));
        bot.setCustomNameVisible(true);
        bot.setPersistent(false);
        bot.setRemoveWhenFarAway(true);
        bot.setCanPickupItems(false);
        bot.setInvulnerable(false);
        AttributeInstance hp = bot.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) hp.setBaseValue(diff.health);
        bot.setHealth(diff.health);
        if (bot instanceof Mob m) m.setAware(false); // kendi kendine saldırmasın, AI'yı biz yönetiriz
        if (bot instanceof Zombie z) {
            z.setBaby(false);
            z.setShouldBurnInDay(false);
        }
        // Mannequin: tag altı açıklama (yoksa "NPC" yazar). Eski sürümde sessizce atlanır.
        try {
            String d = plugin.getConfig().getString("bot.description", "");
            Object comp = d.isEmpty() ? null : Text.parse(d, ph);
            bot.getClass().getMethod("setDescription", net.kyori.adventure.text.Component.class).invoke(bot, comp);
        } catch (Throwable ignored) {
        }
    }

    private ItemStack item(Material m, Enchantment e, int lvl) {
        ItemStack it = new ItemStack(m);
        if (lvl > 0) {
            ItemMeta meta = it.getItemMeta();
            meta.addEnchant(e, lvl, true);
            it.setItemMeta(meta);
        }
        return it;
    }

    /** Botun setini otomatik giydirir. */
    void equip() {
        EntityEquipment eq = bot.getEquipment();
        if (eq == null) return;
        eq.setHelmet(item(Material.valueOf(diff.armor + "_HELMET"), Enchantment.PROTECTION, diff.protection));
        eq.setChestplate(item(Material.valueOf(diff.armor + "_CHESTPLATE"), Enchantment.PROTECTION, diff.protection));
        eq.setLeggings(item(Material.valueOf(diff.armor + "_LEGGINGS"), Enchantment.PROTECTION, diff.protection));
        eq.setBoots(item(Material.valueOf(diff.armor + "_BOOTS"), Enchantment.PROTECTION, diff.protection));
        eq.setItemInMainHand(item(Material.valueOf(diff.sword), Enchantment.SHARPNESS, diff.sharpness));
        eq.setItemInOffHand(totems > 0 ? new ItemStack(Material.TOTEM_OF_UNDYING) : new ItemStack(Material.AIR));
    }

    void activate() {
        if (active) return;
        active = true;
        nextMelee = tick + 10;
        nextExplosive = tick + Math.max(10, diff.explosiveInterval / 2);
        plugin.msg(owner, "bot-awake", "difficulty", diff.display);
    }

    /** Ölümcül hasarda totem patlatır. */
    void popTotem() {
        totems--;
        for (PotionEffect e : bot.getActivePotionEffects()) bot.removePotionEffect(e.getType());
        bot.setHealth(1.0);
        bot.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
        bot.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 100, 1));
        bot.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
        Location l = bot.getLocation().add(0, 1, 0);
        bot.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l, 40, 0.3, 0.5, 0.3, 0.4);
        bot.getWorld().playSound(l, Sound.ITEM_TOTEM_USE, 1f, 1f);
        EntityEquipment eq = bot.getEquipment();
        if (eq != null) eq.setItemInOffHand(totems > 0 ? new ItemStack(Material.TOTEM_OF_UNDYING) : new ItemStack(Material.AIR));
        plugin.msg(owner, "totem-pop", "left", String.valueOf(totems));
    }

    private void tick() {
        if (ended) return;
        tick += 2;
        if (bot.isDead()) return;
        if (!bot.isValid()) {
            plugin.end(this, null);
            return;
        }
        Location ol = ownerLoc, bl = bot.getLocation();
        if (ol.getWorld() != bl.getWorld() || ol.distanceSquared(bl) > maxDist * maxDist) {
            plugin.end(this, "too-far");
            return;
        }
        if (!active) return; // hasar alana kadar bekler

        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Vector to = ol.toVector().subtract(bl.toVector());
        double dist = to.length();
        Vector flat = new Vector(to.getX(), 0, to.getZ());
        double fd = flat.length();
        if (fd < 0.001) flat = new Vector(1, 0, 0); else flat.multiply(1.0 / fd);

        // Hedefe dön
        Location look = bl.clone();
        look.setDirection(to);
        bot.setRotation(look.getYaw(), look.getPitch());

        // Hareket: yaklaş / uzaklaş + yan adım (strafe). Yeni vurulduysa knockback'i bozma.
        if (bot.getNoDamageTicks() <= 14) {
            if (tick >= strafeUntil) {
                strafeDir = rnd.nextBoolean() ? 1 : -1;
                strafeUntil = tick + 30 + rnd.nextInt(40);
            }
            double approach = fd > 2.2 ? 1.0 : (fd < 1.2 ? -0.6 : 0.3);
            Vector perp = new Vector(-flat.getZ(), 0, flat.getX()).multiply(strafeDir * 0.3);
            Vector mv = flat.clone().multiply(approach).add(perp);
            double y = bot.getVelocity().getY();
            if (mv.lengthSquared() > 1e-4) {
                mv.normalize().multiply(diff.speed);
                if (bot.isOnGround()) {
                    Block front = bl.clone().add(mv.clone().normalize().multiply(0.8)).getBlock();
                    if (front.getType().isSolid() && front.getRelative(BlockFace.UP).isPassable()) y = 0.42;
                }
            }
            bot.setVelocity(new Vector(mv.getX(), y, mv.getZ()));
        }

        // Kılıç
        if (fd <= diff.meleeRange && Math.abs(to.getY()) < 2.5 && tick >= nextMelee) {
            nextMelee = tick + diff.meleeInterval;
            bot.swingMainHand();
            owner.getScheduler().run(plugin, t -> owner.damage(diff.meleeDamage, bot), null);
        }

        // Altın elma
        AttributeInstance hp = bot.getAttribute(Attribute.MAX_HEALTH);
        double max = hp != null ? hp.getValue() : 20;
        if (gapples > 0 && bot.getHealth() <= 8 && tick >= nextEat) {
            gapples--;
            nextEat = tick + 60;
            bot.setHealth(Math.min(max, bot.getHealth() + 8));
            bot.setAbsorptionAmount(4);
            bot.getWorld().playSound(bl, Sound.ENTITY_GENERIC_EAT, 1f, 1f);
            plugin.msg(owner, "bot-ate", "left", String.valueOf(gapples));
        }

        // Kristal / anchor
        if (tick >= nextExplosive && dist <= diff.explosiveRange) {
            nextExplosive = tick + diff.explosiveInterval + rnd.nextInt(Math.max(1, diff.explosiveInterval / 4));
            boolean useAnchor = rnd.nextDouble() < diff.anchorChance;
            Location ref = ol.clone(), botAt = bl.clone();
            // Blok işlemleri o konumun bölge thread'inde yapılır (Folia)
            plugin.debug("explosive tetiklendi: " + (useAnchor ? "anchor" : "kristal") + ", mesafe=" + String.format("%.1f", dist));
            Bukkit.getRegionScheduler().execute(plugin, ref, () -> {
                if (ended) return;
                try {
                    Block base = findSpot(ref, botAt);
                    if (base == null) {
                        plugin.debug("uygun zemin bulunamadı (findSpot null)");
                        return;
                    }
                    plugin.debug("yerleştiriliyor: " + base.getX() + "," + base.getY() + "," + base.getZ());
                    if (useAnchor) anchor(base); else crystal(base);
                } catch (Throwable t) {
                    plugin.getLogger().severe("Kristal/anchor hatası: " + t);
                    t.printStackTrace();
                }
            });
        }
    }

    private static double hdist(Location a, Location b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    /** Oyuncunun yakınında obsidyen/kristal koyulabilecek zemin bloğu seçer. */
    private Block findSpot(Location ol, Location botLoc) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        World w = ol.getWorld();
        int s = (int) Math.max(1, Math.round(diff.accuracy));
        for (int i = 0; i < 14; i++) {
            int x = ol.getBlockX() + rnd.nextInt(-s, s + 1);
            int z = ol.getBlockZ() + rnd.nextInt(-s, s + 1);
            for (int y = ol.getBlockY() + 1; y >= ol.getBlockY() - 3; y--) {
                Block b = w.getBlockAt(x, y, z);
                if (!b.getType().isSolid() || b.isLiquid()) continue;
                if (b.getState(false) instanceof TileState
                        || !b.getRelative(BlockFace.UP).isPassable()
                        || !b.getRelative(0, 2, 0).isPassable()) break;
                Location c = b.getLocation().add(0.5, 1, 0.5);
                if (hdist(c, ol) < 1.1 || hdist(c, botLoc) < 1.8) break;
                return b;
            }
        }
        return null;
    }

    private static Runnable once(Runnable r) {
        boolean[] done = {false};
        return () -> {
            if (done[0]) return;
            done[0] = true;
            r.run();
        };
    }

    /** Obsidyen koy -> kristal koy -> patlat. Sonra bloğu eski haline getir. */
    private void crystal(Block base) {
        World w = base.getWorld();
        BlockData old = base.getBlockData();
        boolean change = old.getMaterial() != Material.OBSIDIAN && old.getMaterial() != Material.BEDROCK;
        if (change) base.setType(Material.OBSIDIAN, false);
        Location cl = base.getLocation().add(0.5, 1, 0.5);
        EnderCrystal c = w.spawn(cl, EnderCrystal.class, e -> {
            e.setShowingBottom(false);
            e.setPersistent(false);
        });
        plugin.botCrystals.add(c.getUniqueId());
        Runnable fin = once(() -> Bukkit.getRegionScheduler().execute(plugin, cl, () -> {
            plugin.botCrystals.remove(c.getUniqueId());
            if (c.isValid()) c.remove();
            if (change) base.setBlockData(old, false);
        }));
        cleanups.add(fin);
        Bukkit.getRegionScheduler().runDelayed(plugin, cl, t -> {
            if (!ended && c.isValid()) {
                lastDetonate = System.currentTimeMillis();
                c.remove();
                w.createExplosion(cl, 6f, false, false, null);
            }
            fin.run();
        }, diff.detonateDelay);
    }

    /** Respawn anchor koy, doldur, patlat (overworld'de patlar). */
    private void anchor(Block base) {
        World w = base.getWorld();
        Block b = base.getRelative(BlockFace.UP);
        BlockData old = b.getBlockData();
        b.setType(Material.RESPAWN_ANCHOR, false);
        if (b.getBlockData() instanceof RespawnAnchor ra) {
            ra.setCharges(1);
            b.setBlockData(ra, false);
        }
        Location cl = b.getLocation().add(0.5, 0.5, 0.5);
        Runnable fin = once(() -> Bukkit.getRegionScheduler().execute(plugin, cl, () -> b.setBlockData(old, false)));
        cleanups.add(fin);
        Bukkit.getRegionScheduler().runDelayed(plugin, cl, t -> {
            boolean boom = !ended;
            fin.run();
            if (boom) {
                lastDetonate = System.currentTimeMillis();
                w.createExplosion(cl, 5f, false, false, null);
            }
        }, diff.detonateDelay);
    }

    /** Oturumu bitirir; yerleştirilen blokları ve kristalleri temizler. */
    void stop() {
        if (ended) return;
        ended = true;
        try {
            if (botTask != null) botTask.cancel();
            if (ownerTask != null) ownerTask.cancel();
            for (Runnable r : new ArrayList<>(cleanups)) r.run();
            cleanups.clear();
            bot.getScheduler().execute(plugin, () -> {
                if (bot.isValid() && !bot.isDead()) bot.remove();
            }, null, 1L);
        } catch (Exception ignored) {
            // plugin kapanırken scheduler reddedebilir
        }
    }
}
