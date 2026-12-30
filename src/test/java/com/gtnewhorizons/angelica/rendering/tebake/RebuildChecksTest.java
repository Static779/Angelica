package com.gtnewhorizons.angelica.rendering.tebake;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class RebuildChecksTest {

    static final class Sample {
        static void hooked() {}

        static void twice() {
            hooked();
            hooked();
        }

        static void never() {}
    }

    @Test
    void countsTheCallsInTheNamedMethodOnly() throws IOException {
        final byte[] bytes;
        try (InputStream in = Sample.class.getResourceAsStream("RebuildChecksTest$Sample.class")) {
            bytes = in.readAllBytes();
        }
        assertEquals(2, CallSites.countCalls(bytes, List.of("func_1_a", "twice"), List.of("hooked", "func_2_a")));
        assertEquals(0, CallSites.countCalls(bytes, List.of("never"), List.of("hooked")));
        assertEquals(0, CallSites.countCalls(bytes, List.of("gone"), List.of("hooked")));
    }

    private static NBTTagCompound drawer(String item, int amount, boolean locked) {
        final NBTTagCompound stack = new NBTTagCompound(), slot = new NBTTagCompound(), tag = new NBTTagCompound();
        stack.setString("id", item);
        slot.setTag("ItemStack", stack);
        slot.setInteger("Count", amount);
        final NBTTagList slots = new NBTTagList();
        slots.appendTag(slot);
        tag.setTag("Slots", slots);
        tag.setInteger("Count", amount);
        if (locked) tag.setByte("Lock", (byte) 1);
        return tag;
    }

    @Test
    void onlyAmountsAreLeftOutOfAPacket() {
        final NBTTagCompound packet = drawer("iron", 64, false);
        final NBTTagCompound seen = StorageDrawersBaker.withoutAmounts(packet);
        assertEquals(seen, StorageDrawersBaker.withoutAmounts(drawer("iron", 3, false)));
        assertNotEquals(seen, StorageDrawersBaker.withoutAmounts(drawer("gold", 64, false)));
        assertNotEquals(seen, StorageDrawersBaker.withoutAmounts(drawer("iron", 64, true)));
        assertEquals(drawer("iron", 64, false), packet);
    }

    @Test
    void whatOnlyTheServerWritesIsNoChange() {
        final NBTTagCompound server = drawer("iron", 64, false), client = drawer("iron", 64, false);
        server.setByte("Lock", (byte) 0);
        server.getTagList("Slots", 10).getCompoundTagAt(0).getCompoundTag("ItemStack").setByte("Count", (byte) 64);
        client.getTagList("Slots", 10).getCompoundTagAt(0).getCompoundTag("ItemStack").setByte("Count", (byte) 1);
        assertEquals(StorageDrawersBaker.withoutAmounts(client), StorageDrawersBaker.withoutAmounts(server));
    }
}
