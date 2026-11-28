package com.roland.itemdatabase.data;

import com.roland.itemdatabase.gui.WishlistToast;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class WishlistChatListener {

    // Matches "[HH:MM:SS] Player got <Item> from <Crate>!"
    // Supports apostrophes, symbols, Roman numerals, and wrapped multi-line chat messages
    private static final Pattern CRATE_WIN_PATTERN = Pattern.compile(
            "(?:^|\\[\\d{2}:\\d{2}:\\d{2}\\]\\s*)([a-zA-Z0-9_]{3,16})\\s+got\\s+(.+?)\\s+from\\s+(.+?)(?:!|$)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    // Strips Minecraft color codes (§a, &e) and decorative crate symbols (✦, ❀, ★, etc.)
    private static final Pattern CLEAN_PATTERN = Pattern.compile(
            "(?i)[&§][0-9a-fk-or]|[\uD83D\uDC80\u2726\u2727\u25C6\u25C7\u25BA\u25C4\u2605\u2606\u2744\u26A1\u2748\u273F\u22EE\u2022\u2550\u2500]+"
    );

    public static void register() {
        // Modify incoming game broadcasts to attach a clickable database link when the item exists in the DB
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            if (overlay || message == null) return message;
            return processIncomingBroadcast(message, true);
        });

        // Also monitor standard chat events in case the server routes broadcasts through CHAT
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) -> {
            if (message != null) {
                processIncomingBroadcast(message, false);
            }
        });
    }

    private static Component processIncomingBroadcast(Component component, boolean allowModify) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return component;

        // Normalize spaces and newlines so wrapped chat lines parse cleanly
        String rawText = component.getString().replace("\r", " ").replace("\n", " ").trim();
        String clean = CLEAN_PATTERN.matcher(rawText).replaceAll(" ").replaceAll("\\s+", " ").trim();

        Matcher matcher = CRATE_WIN_PATTERN.matcher(clean);
        if (!matcher.find()) {
            return component;
        }

        String playerName = matcher.group(1).trim();
        String capturedItem = matcher.group(2).trim();
        String capturedCrate = matcher.group(3).trim();

        // 1. Check if this item exists in the loaded ItemDatabase cache
        ItemEntry dbItem = DatabaseManager.findItemFromBroadcast(capturedItem, capturedCrate);

        // 2. Check Wishlist Alert (only for other players' rolls when wishlist is non-empty)
        if (CollectionManager.getWishlistCount() > 0
                && !playerName.equalsIgnoreCase(client.player.getName().getString())) {
            ItemEntry matchedWishlistItem = (dbItem != null && CollectionManager.isWishlisted(dbItem))
                    ? dbItem
                    : findMatchingWishlistItem(capturedItem);

            if (matchedWishlistItem != null) {
                triggerWishlistAlert(playerName, matchedWishlistItem, capturedCrate);
            }
        }

        // 3. If the item is not in the database (or modification isn't supported on this event), leave untouched
        if (!allowModify || dbItem == null) {
            return component;
        }

        // 4. Append a clickable [📖] badge preserving the original broadcast text and server hover events
        boolean owned = CollectionManager.isOwned(dbItem);
        String ownedLine = owned ? "\n§a✔ Owned" : "\n§7✖ Unowned";

        MutableComponent inspectBadge = Component.literal(" §d[📖]")
                .setStyle(Component.empty().getStyle()
                        .withClickEvent(new ClickEvent.RunCommand("/idb id " + dbItem.id()))
                        .withHoverEvent(new HoverEvent.ShowText(
                                Component.literal("§dClick to open §f" + dbItem.getCleanName() + " §din Item Database" + ownedLine)
                        )));

        return component.copy().append(inspectBadge);
    }

    /**
     * Fallback wishlist matcher across all loaded items.
     */
    private static ItemEntry findMatchingWishlistItem(String capturedName) {
        String test = normalize(capturedName);

        for (ItemEntry item : DatabaseManager.CRATE_ITEMS.values()) {
            if (CollectionManager.isWishlisted(item) && normalize(item.itemName()).equals(test)) {
                return item;
            }
        }

        for (ItemEntry item : DatabaseManager.MISC_ITEMS.values()) {
            if (CollectionManager.isWishlisted(item) && normalize(item.itemName()).equals(test)) {
                return item;
            }
        }

        return null;
    }

    private static void triggerWishlistAlert(String player, ItemEntry item, String crate) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;

        // 1. Audio chime
        client.execute(() -> client.getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.2F, 1.0F)
        ));

        // 2. Popup Toast
        client.getToastManager().addToast(new WishlistToast(player, item.itemName(), crate));

        // 3. Clickable Chat Alert with [MSG] and [VIEW]
        MutableComponent prefix = Component.literal("\n§6★ §e§lWISHLIST ALERT §6★ §7| ");
        MutableComponent body = Component.literal("§b" + player + " §7just won §d" + item.itemName() + " §7from §e" + crate + "§7! ");

        MutableComponent msgBtn = Component.literal("§a§l[MSG]§r")
                .setStyle(Component.empty().getStyle()
                        .withClickEvent(new ClickEvent.SuggestCommand("/msg " + player + " "))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Click to whisper §b" + player))));

        MutableComponent viewBtn = Component.literal(" §e§l[VIEW]§r\n")
                .setStyle(Component.empty().getStyle()
                        .withClickEvent(new ClickEvent.RunCommand("/idb id " + item.id()))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Click to inspect §d" + item.getCleanName() + " §7in database"))));

        client.player.sendSystemMessage(prefix.append(body).append(msgBtn).append(viewBtn));
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return CLEAN_PATTERN.matcher(s).replaceAll("")
                .replaceAll("[^a-zA-Z0-9]", "")
                .toLowerCase()
                .trim();
    }
}