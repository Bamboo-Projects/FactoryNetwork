package dev.devpanda.factorynetwork.network.packet;

import dev.devpanda.factorynetwork.FactoryNetwork;
import dev.devpanda.factorynetwork.analyser.AnalyserData;
import dev.devpanda.factorynetwork.client.ClientAnalyserState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.List;

/**
 * The network, for the analyser.
 *
 * <p>Goes to the player continuously as long as they hold the tool in hand —
 * a network changes while you stand in front of it, and a frozen picture would
 * be the opposite of helpful when tracking down a fault.
 *
 * <p>The caps are generous, but present: a network with ten thousand cables
 * would otherwise turn every touch of the tool into a transfer you can feel.
 */
public record AnalyserDataPacket(List<AnalyserData.Node> nodes, List<AnalyserData.Link> links,
                                 AnalyserData.Summary summary, List<AnalyserData.Heat> heat,
                                 List<AnalyserData.Floating> floating)
        implements CustomPacketPayload {

    public static final int MAX_NODES = 2048;
    public static final int MAX_LINKS = 8192;

    public static final Type<AnalyserDataPacket> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(FactoryNetwork.MOD_ID, "analyser_data"));

    private static final StreamCodec<RegistryFriendlyByteBuf, AnalyserData.Node> NODE =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AnalyserData.Node::pos,
                    ByteBufCodecs.idMapper(i -> AnalyserData.NodeState.values()[i], Enum::ordinal),
                    AnalyserData.Node::state,
                    ByteBufCodecs.stringUtf8(128), AnalyserData.Node::label,
                    AnalyserData.Node::new);

    private static final StreamCodec<RegistryFriendlyByteBuf, AnalyserData.Link> LINK =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AnalyserData.Link::from,
                    BlockPos.STREAM_CODEC, AnalyserData.Link::to,
                    ByteBufCodecs.idMapper(i -> AnalyserData.LinkState.values()[i], Enum::ordinal),
                    AnalyserData.Link::state,
                    ByteBufCodecs.VAR_INT, AnalyserData.Link::load,
                    ByteBufCodecs.VAR_INT, AnalyserData.Link::capacity,
                    AnalyserData.Link::new);

    /**
     * Written by hand: {@code composite} carries at most six fields, and the
     * summary has seven.
     */
    private static final StreamCodec<RegistryFriendlyByteBuf, AnalyserData.Summary> SUMMARY =
            StreamCodec.of(
                    (buffer, summary) -> {
                        buffer.writeVarInt(summary.devices());
                        buffer.writeVarInt(summary.cables());
                        buffer.writeVarInt(summary.starved());
                        buffer.writeVarInt(summary.unnamed());
                        buffer.writeVarInt(summary.duplicates());
                        buffer.writeVarInt(summary.tightLinks());
                        buffer.writeVarInt(summary.fullLinks());
                    },
                    buffer -> new AnalyserData.Summary(
                            buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                            buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                            buffer.readVarInt()));

    private static final StreamCodec<RegistryFriendlyByteBuf, AnalyserData.Heat> HEAT =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AnalyserData.Heat::pos,
                    ByteBufCodecs.VAR_INT, AnalyserData.Heat::micros,
                    AnalyserData.Heat::new);

    private static final StreamCodec<RegistryFriendlyByteBuf, AnalyserData.Floating> FLOATING =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AnalyserData.Floating::pos,
                    ByteBufCodecs.stringUtf8(2048).apply(ByteBufCodecs.list(
                            dev.devpanda.factorynetwork.analyser.AnalyserScan.FLOATING_LINES)),
                    AnalyserData.Floating::lines,
                    AnalyserData.Floating::new);

    public static final StreamCodec<RegistryFriendlyByteBuf, AnalyserDataPacket> STREAM_CODEC =
            StreamCodec.composite(
                    NODE.apply(ByteBufCodecs.list(MAX_NODES)), AnalyserDataPacket::nodes,
                    LINK.apply(ByteBufCodecs.list(MAX_LINKS)), AnalyserDataPacket::links,
                    SUMMARY, AnalyserDataPacket::summary,
                    HEAT.apply(ByteBufCodecs.list(MAX_NODES)), AnalyserDataPacket::heat,
                    FLOATING.apply(ByteBufCodecs.list(256)), AnalyserDataPacket::floating,
                    AnalyserDataPacket::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(AnalyserDataPacket packet, IPayloadContext context) {
        context.enqueueWork(() -> ClientAnalyserState.accept(packet));
    }
}
