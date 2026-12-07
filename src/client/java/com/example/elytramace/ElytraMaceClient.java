package com.example.elytramace;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Fully automatic elytra + mace combo (Fabric, Minecraft 26.3, Mojang names).
 * Press R to toggle.
 */
public class ElytraMaceClient implements ClientModInitializer {

    // ---- tuning ----
    private static final double TRIGGER_RANGE = 14.0;
    private static final double ATTACK_REACH = 3.0;
    private static final double MIN_HEIGHT = 4.0;
    private static final int TIMEOUT_TICKS = 60;
    private static final int COOLDOWN_TICKS = 40;

    private static final int CHEST_SLOT = 6; // chest armor slot in the player inventory menu

    private enum State { IDLE, FALLING, RESTORE }

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("elytramace", "main"));

    private static KeyMapping toggleKey;
    private static boolean enabled = false;

    private State state = State.IDLE;
    private int prevHotbar = 0;
    private int ticksInState = 0;
    private int cooldown = 0;
    private Player target = null;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.elytramace.toggle", InputConstants.Type.KEYBOARD, InputConstants.KEY_R, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
    }

    private void onTick(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null) return;

        while (toggleKey.consumeClick()) {
            enabled = !enabled;
            state = State.IDLE;
            player.sendSystemMessage(Component.literal("ElytraMace: " + (enabled ? "ON" : "OFF")));
        }
        if (!enabled) return;
        if (cooldown > 0) { cooldown--; return; }

        ticksInState++;

        switch (state) {
            case IDLE -> tickIdle(client, player);
            case FALLING -> tickFalling(client, player);
            case RESTORE -> tickRestore(client, player);
        }
    }

    // IDLE: look for a target while gliding
    private void tickIdle(Minecraft client, LocalPlayer player) {
        if (!player.isFallFlying()) return;
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;

        Player best = null;
        double bestDist = TRIGGER_RANGE;
        for (Player other : client.level.players()) {
            if (other == player || other.isSpectator() || !other.isAlive()) continue;
            double d = player.distanceTo(other);
            boolean above = player.getY() - other.getY() >= MIN_HEIGHT;
            if (d < bestDist && above) { best = other; bestDist = d; }
        }
        if (best == null) return;

        int chestplateSlot = findChestplateSlot(player);
        int maceHotbar = findMaceHotbar(player);
        if (chestplateSlot == -1 || maceHotbar == -1) return; // need both items

        swapWithChestSlot(client, player, chestplateSlot); // elytra -> chestplate
        prevHotbar = player.getInventory().getSelectedSlot();
        player.getInventory().setSelectedSlot(maceHotbar); // select mace

        target = best;
        state = State.FALLING;
        ticksInState = 0;
    }

    // FALLING: drop onto the target and hit
    private void tickFalling(Minecraft client, LocalPlayer player) {
        if (target == null || !target.isAlive() || ticksInState > TIMEOUT_TICKS || player.onGround()) {
            state = State.RESTORE;
            ticksInState = 0;
            return;
        }

        boolean inReach = player.distanceTo(target) <= ATTACK_REACH;
        boolean charged = player.getAttackStrengthScale(0.5f) >= 0.9f;
        boolean smashReady = player.fallDistance > 1.5;

        if (inReach && charged && smashReady) {
            client.gameMode.attack(player, target);
            player.swing(InteractionHand.MAIN_HAND);
            state = State.RESTORE;
            ticksInState = 0;
        }
    }

    // RESTORE: put elytra back, restore hotbar slot
    private void tickRestore(Minecraft client, LocalPlayer player) {
        if (ticksInState < 3) return; // let the hit register first

        int elytraSlot = findItemSlot(player, Items.ELYTRA);
        if (elytraSlot != -1 && !player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            swapWithChestSlot(client, player, elytraSlot);
        }
        player.getInventory().setSelectedSlot(prevHotbar);

        target = null;
        state = State.IDLE;
        ticksInState = 0;
        cooldown = COOLDOWN_TICKS;
    }

    // ---- helpers ----

    /** Swaps the item in `src` with the chest armor slot using 3 pickup clicks. */
    private void swapWithChestSlot(Minecraft client, LocalPlayer player, int src) {
        int id = player.inventoryMenu.containerId;
        client.gameMode.handleContainerInput(id, src, 0, ContainerInput.PICKUP, player);
        client.gameMode.handleContainerInput(id, CHEST_SLOT, 0, ContainerInput.PICKUP, player);
        client.gameMode.handleContainerInput(id, src, 0, ContainerInput.PICKUP, player);
    }

    private int findChestplateSlot(LocalPlayer player) {
        for (int i = 9; i <= 44; i++) {
            if (isChestplate(player.inventoryMenu.getSlot(i).getItem().getItem())) return i;
        }
        return -1;
    }

    private int findItemSlot(LocalPlayer player, Item item) {
        for (int i = 9; i <= 44; i++) {
            if (player.inventoryMenu.getSlot(i).getItem().is(item)) return i;
        }
        return -1;
    }

    private int findMaceHotbar(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getItem(i).is(Items.MACE)) return i;
        }
        return -1;
    }

    private boolean isChestplate(Item item) {
        return item == Items.NETHERITE_CHESTPLATE || item == Items.DIAMOND_CHESTPLATE
                || item == Items.IRON_CHESTPLATE || item == Items.GOLDEN_CHESTPLATE
                || item == Items.CHAINMAIL_CHESTPLATE || item == Items.LEATHER_CHESTPLATE;
    }
}
