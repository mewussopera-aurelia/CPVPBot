package dev.cpvpbot;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

public final class Difficulty {
    public final String key, display, armor, sword;
    public final List<String> aliases = new ArrayList<>();
    public final double health, speed, meleeDamage, meleeRange, explosiveRange, anchorChance, damageMultiplier, accuracy;
    public final int protection, sharpness, totems, gapples, meleeInterval, explosiveInterval, detonateDelay;

    Difficulty(String key, ConfigurationSection s) {
        this.key = key;
        display = s.getString("display", key);
        armor = s.getString("armor", "IRON").toUpperCase();
        sword = s.getString("sword", "IRON_SWORD").toUpperCase();
        for (String a : s.getStringList("aliases")) aliases.add(a.toLowerCase());
        aliases.add(key.toLowerCase());
        health = s.getDouble("health", 20);
        speed = s.getDouble("speed", 0.2);
        meleeDamage = s.getDouble("melee-damage", 5);
        meleeRange = s.getDouble("melee-range", 3.2);
        explosiveRange = s.getDouble("explosive-range", 9);
        anchorChance = s.getDouble("anchor-chance", 0.3);
        damageMultiplier = s.getDouble("damage-multiplier", 1.0);
        accuracy = s.getDouble("accuracy", 2);
        protection = s.getInt("protection", 0);
        sharpness = s.getInt("sharpness", 0);
        totems = s.getInt("totems", 0);
        gapples = s.getInt("gapples", 0);
        meleeInterval = Math.max(2, s.getInt("melee-interval", 16));
        explosiveInterval = Math.max(4, s.getInt("explosive-interval", 60));
        detonateDelay = Math.max(1, s.getInt("detonate-delay", 6));
    }
}
