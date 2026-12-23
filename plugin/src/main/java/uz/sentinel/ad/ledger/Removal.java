package uz.sentinel.ad.ledger;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Takes an amount of one material out of inventories and off the ground, keeping the very items (names, custom data) for the backup. */
final class Removal {
    private final Material material;
    private final int wanted;
    private int left;
    private final List<ItemStack> items = new ArrayList<>();

    Removal(Material material, int wanted) {
        this.material = material;
        this.wanted = Math.max(0, wanted);
        this.left = this.wanted;
    }

    int left() { return left; }
    int taken() { return wanted - left; }

    /** What was taken, equal items added up (an amount may be more than one stack). */
    List<ItemStack> items() { return items; }

    Removal from(Inventory inv) {
        if (left <= 0) return this;
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != material) continue;
            int n = keep(item);
            if (n == item.getAmount()) inv.setItem(i, null); else { item.setAmount(item.getAmount() - n); inv.setItem(i, item); }
        }
        return this;
    }

    Removal from(Item ground) {
        ItemStack s = ground.getItemStack();
        if (left <= 0 || s.getType() != material) return this;
        int n = keep(s);
        if (n == s.getAmount()) ground.remove(); else { s.setAmount(s.getAmount() - n); ground.setItemStack(s); }
        return this;
    }

    private int keep(ItemStack item) {
        int n = Math.min(left, item.getAmount());
        left -= n;
        for (ItemStack same : items) {
            if (same.isSimilar(item)) { same.setAmount(same.getAmount() + n); return n; }
        }
        ItemStack copy = item.clone();
        copy.setAmount(n);
        items.add(copy);
        return n;
    }
}
