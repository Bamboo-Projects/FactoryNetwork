package dev.devpanda.factorynetwork.network;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.network.packet.DeviceSnapshotPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceSnapshotPacketTest {

    /**
     * A tank that accepts several fluids: the line carries its key and all the
     * names. Over the limit, encoding fails and the player is disconnected.
     */
    @Test
    void aTankLineWithManyFluidsFitsThroughTheWire() {
        String line = Msg.of("msg.factorynetwork.device_snapshot_packet.tank_accepts", 0,
                String.join(", ", java.util.Collections.nCopies(20, "Liquid Hydrogen Chloride")));
        var levels = new DeviceSnapshotPacket.Levels(0, 0, List.of(line));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            DeviceSnapshotPacket.Levels.STREAM_CODEC.encode(buffer, levels);
            assertEquals(levels, DeviceSnapshotPacket.Levels.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
