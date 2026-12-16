package io.github.connerkward.liarsdice.client;

import io.github.connerkward.liarsdice.Net;
import net.minecraft.client.Minecraft;

/** Client-only: route a table state to the open dice screen, or open one. Loaded only on a client. */
public final class ClientHooks {
    private ClientHooks() {}

    public static void onState(Net.TableState s) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DiceTableScreen open && open.pos().equals(s.pos())) {
            if (s.phase() == Net.PHASE_CLOSED) open.closeQuietly();
            else open.update(s);
        } else if (s.open() && s.phase() != Net.PHASE_CLOSED) {
            mc.setScreen(new DiceTableScreen(s));
        }
    }
}
