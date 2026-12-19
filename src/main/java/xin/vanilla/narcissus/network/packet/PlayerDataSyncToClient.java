package xin.vanilla.narcissus.network.packet;

import lombok.Getter;
import net.minecraft.nbt.CompoundTag;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import xin.vanilla.banira.common.data.KeyValue;
import xin.vanilla.banira.common.network.BaniraNetworkContext;
import xin.vanilla.banira.common.network.BaniraPacketBuffer;
import xin.vanilla.banira.common.network.SplitPacket;
import xin.vanilla.banira.common.util.DateUtils;
import xin.vanilla.narcissus.data.PlayerAccess;
import xin.vanilla.narcissus.data.SafeWorldCoordinate;
import xin.vanilla.narcissus.data.TeleportRecord;
import xin.vanilla.narcissus.data.player.PlayerTeleportData;
import xin.vanilla.narcissus.integration.map.MapWaypointSync;
import xin.vanilla.narcissus.internal.client.NarcissusClientSyncState;
import xin.vanilla.narcissus.internal.network.NarcissusNbtPacketCodec;
import xin.vanilla.narcissus.network.NetworkPacket;

import java.util.*;
import java.util.stream.Collectors;

@Getter
public class PlayerDataSyncToClient extends SplitPacket
        implements SplitPacket.MergeableSplitPacket<PlayerDataSyncToClient>,
        SplitPacket.SplittableSplitPacket<PlayerDataSyncToClient>,
        NetworkPacket {

    private final UUID playerUUID;
    private final Date lastCardTime;
    private final Date lastTpTime;
    private final int teleportCard;
    private final List<TeleportRecord> teleportRecords;
    private final Map<KeyValue<String, String>, SafeWorldCoordinate> homeCoordinate;
    private final Map<String, String> defaultHome;
    // Local-only completion marker; registerSplit invokes the handler only after assembly.
    private boolean assembledSnapshot;
    /**
     * 黑白名单等；分片时仅首片携带完整内容，合并时取首片。
     */
    private CompoundTag accessTag;
    /**
     * 各传送指令倒计时配置；分片规则同 {@link #accessTag}。
     */
    private CompoundTag tpCountdownTag;

    public PlayerDataSyncToClient(UUID playerUUID, PlayerTeleportData data) {
        super();
        this.playerUUID = playerUUID;
        this.lastCardTime = data.getLastCardTime();
        this.lastTpTime = data.getLastTpTime();
        this.teleportCard = data.getTeleportCard();
        this.teleportRecords = data.getTeleportRecords();
        this.homeCoordinate = data.getHomeCoordinate();
        this.defaultHome = data.getDefaultHome();
        this.accessTag = data.getAccess().writeToNBT();
        this.tpCountdownTag = data.writeTeleportCountdownToNbt();
    }

    public PlayerDataSyncToClient(BaniraPacketBuffer buffer) {
        super(buffer);
        this.playerUUID = buffer.readUuid();
        this.lastCardTime = DateUtils.format(buffer.readUtf());
        this.lastTpTime = DateUtils.format(buffer.readUtf());
        this.teleportCard = buffer.readInt();

        this.teleportRecords = new ArrayList<>();
        int size = checkedCount(buffer.readInt(), getChunkSize());
        for (int i = 0; i < size; i++) {
            this.teleportRecords.add(TeleportRecord.readFromNBT(NarcissusNbtPacketCodec.read(buffer)));
        }

        this.homeCoordinate = new LinkedHashMap<>();
        int homeSize = checkedCount(buffer.readInt(), getChunkSize());
        for (int i = 0; i < homeSize; i++) {
            this.homeCoordinate.put(new KeyValue<>(buffer.readUtf(), buffer.readUtf()),
                    SafeWorldCoordinate.fromTag(NarcissusNbtPacketCodec.read(buffer)));
        }

        this.defaultHome = new HashMap<>();
        int defaultSize = checkedCount(buffer.readInt(), 4096);
        for (int i = 0; i < defaultSize; i++) {
            this.defaultHome.put(buffer.readUtf(), buffer.readUtf());
        }
        this.accessTag = NarcissusNbtPacketCodec.read(buffer);
        if (this.accessTag == null) {
            this.accessTag = new CompoundTag();
        }
        this.tpCountdownTag = NarcissusNbtPacketCodec.read(buffer);
        if (this.tpCountdownTag == null) {
            this.tpCountdownTag = new CompoundTag();
        }
    }

    public PlayerDataSyncToClient(List<PlayerDataSyncToClient> packets) {
        super();
        this.assembledSnapshot = true;
        this.playerUUID = packets.get(0).playerUUID;
        this.lastCardTime = packets.get(0).lastCardTime;
        this.lastTpTime = packets.get(0).lastTpTime;
        this.teleportCard = packets.get(0).teleportCard;
        this.teleportRecords = packets.stream()
                .map(PlayerDataSyncToClient::getTeleportRecords)
                .flatMap(Collection::stream)
                .sorted(Comparator.comparing(TeleportRecord::getTeleportTime))
                .collect(Collectors.toList());
        this.homeCoordinate = packets.stream()
                .map(PlayerDataSyncToClient::getHomeCoordinate)
                .flatMap(map -> map.entrySet().stream())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (v1, v2) -> v1, LinkedHashMap::new));
        this.defaultHome = packets.get(0).defaultHome;
        CompoundTag mergedAccess = packets.get(0).accessTag;
        this.accessTag = mergedAccess != null ? mergedAccess.copy() : new CompoundTag();
        CompoundTag mergedCd = packets.get(0).tpCountdownTag;
        this.tpCountdownTag = mergedCd != null ? mergedCd.copy() : new CompoundTag();
    }

    private PlayerDataSyncToClient(UUID playerUUID, Date lastCardTime, Date lastTpTime, int teleportCard) {
        super();
        this.playerUUID = playerUUID;
        this.lastCardTime = lastCardTime;
        this.lastTpTime = lastTpTime;
        this.teleportCard = teleportCard;
        this.teleportRecords = new ArrayList<>();
        this.homeCoordinate = new LinkedHashMap<>();
        this.defaultHome = new HashMap<>();
        this.accessTag = new CompoundTag();
        this.tpCountdownTag = new CompoundTag();
    }

    public void toBytes(BaniraPacketBuffer buffer) {
        super.toBytes(buffer);
        buffer.writeUuid(playerUUID);
        buffer.writeUtf(DateUtils.toDateTimeString(this.lastCardTime));
        buffer.writeUtf(DateUtils.toDateTimeString(this.lastTpTime));
        buffer.writeInt(this.teleportCard);
        buffer.writeInt(this.teleportRecords.size());
        for (TeleportRecord record : this.teleportRecords) {
            NarcissusNbtPacketCodec.write(buffer, record.writeToNBT());
        }
        buffer.writeInt(this.homeCoordinate.size());
        for (Map.Entry<KeyValue<String, String>, SafeWorldCoordinate> entry : this.homeCoordinate.entrySet()) {
            buffer.writeUtf(entry.getKey().key());
            buffer.writeUtf(entry.getKey().value());
            NarcissusNbtPacketCodec.write(buffer, entry.getValue().toTag());
        }
        buffer.writeInt(this.defaultHome.size());
        for (Map.Entry<String, String> entry : this.defaultHome.entrySet()) {
            buffer.writeUtf(entry.getKey());
            buffer.writeUtf(entry.getValue());
        }
        NarcissusNbtPacketCodec.write(buffer, this.accessTag != null ? this.accessTag : new CompoundTag());
        NarcissusNbtPacketCodec.write(buffer, this.tpCountdownTag != null ? this.tpCountdownTag : new CompoundTag());
    }

    public static void handle(PlayerDataSyncToClient packet, BaniraNetworkContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> {
                if (MapWaypointSync.accepts(ctx.connectionKey())
                        && (packet.assembledSnapshot || packet.getTotal() == 1)) ClientSide.handle(packet);
            });
        }
        ctx.markHandled();
    }

    @Override
    public int getChunkSize() {
        return 100;
    }

    @Override
    public PlayerDataSyncToClient mergePackets(List<PlayerDataSyncToClient> packets) {
        for (PlayerDataSyncToClient packet : packets) {
            if (!playerUUID.equals(packet.playerUUID)) return null;
        }
        return new PlayerDataSyncToClient(packets);
    }

    @SuppressWarnings("unchecked")
    @Override
    public List<PlayerDataSyncToClient> splitPacket() {
        List<PlayerDataSyncToClient> result = new ArrayList<>();
        KeyValue<String, String>[] keyArray = this.homeCoordinate.keySet().toArray(new KeyValue[0]);
        int teleportIndex = 0;
        int homeIndex = 0;

        int totalChunks = (int) Math.ceil((double) (teleportRecords.size() + homeCoordinate.size()) / getChunkSize());

        for (int i = 0; i < totalChunks; i++) {
            PlayerDataSyncToClient packet = new PlayerDataSyncToClient(this.playerUUID, this.lastCardTime, this.lastTpTime, this.teleportCard);
            for (int j = 0; j < getChunkSize() && teleportIndex < teleportRecords.size(); j++) {
                packet.teleportRecords.add(this.teleportRecords.get(teleportIndex));
                teleportIndex++;
            }
            for (int j = 0; j < getChunkSize() && homeIndex < keyArray.length; j++) {
                packet.homeCoordinate.put(keyArray[homeIndex], this.homeCoordinate.get(keyArray[homeIndex]));
                homeIndex++;
            }

            if (i == 0) {
                packet.defaultHome.putAll(this.defaultHome);
                packet.accessTag = this.accessTag != null ? this.accessTag.copy() : new CompoundTag();
                packet.tpCountdownTag = this.tpCountdownTag != null ? this.tpCountdownTag.copy() : new CompoundTag();
            }
            packet.setSort(i);
            result.add(packet);
        }

        int totalPackets = result.size();
        for (PlayerDataSyncToClient packet : result) {
            packet.setId(this.getId());
            packet.setTotal(totalPackets);
        }
        if (result.isEmpty()) {
            PlayerDataSyncToClient packet = new PlayerDataSyncToClient(this.playerUUID, this.lastCardTime, this.lastTpTime, this.teleportCard);
            packet.setSort(0);
            packet.setId(this.getId());
            packet.setTotal(1);
            packet.defaultHome.putAll(this.defaultHome);
            packet.accessTag = this.accessTag != null ? this.accessTag.copy() : new CompoundTag();
            packet.tpCountdownTag = this.tpCountdownTag != null ? this.tpCountdownTag.copy() : new CompoundTag();
            result.add(packet);
        }
        return result;
    }

    private static final class ClientSide {
        public static final Logger LOGGER = LogManager.getLogger();

        public static void handle(PlayerDataSyncToClient packet) {
            net.minecraft.client.player.LocalPlayer player = net.minecraft.client.Minecraft.getInstance().player;
            if (player != null && player.getUUID().equals(packet.playerUUID)) {
                try {
                    PlayerTeleportData clientData = PlayerTeleportData.getData(player);
                    clientData.copyFrom(getData(packet));
                    NarcissusClientSyncState.markPlayerDataReceived();
                    MapWaypointSync.snapshot(WaypointSyncToClient.Type.HOME, packet.homeCoordinate);
                    LOGGER.debug("Client: Player data received successfully.");
                } catch (Exception ignored) {
                    LOGGER.debug("Client: Player data received failed.");
                }
            }
        }

        public static PlayerTeleportData getData(PlayerDataSyncToClient packet) {
            net.minecraft.client.player.LocalPlayer player = net.minecraft.client.Minecraft.getInstance().player;
            if (player == null) {
                return null;
            }
            PlayerTeleportData data = PlayerTeleportData.getData(player);
            if (data == null) {
                return null;
            }

            data.setLastCardTime(packet.lastCardTime);
            data.setLastTpTime(packet.lastTpTime);
            data.setTeleportCard(packet.teleportCard);
            data.setTeleportRecords(packet.teleportRecords);
            data.setHomeCoordinate(new LinkedHashMap<>(packet.homeCoordinate));
            data.setDefaultHome(new HashMap<>(packet.defaultHome));
            data.setAccess(PlayerAccess.readFromNBT(packet.accessTag != null ? packet.accessTag : new CompoundTag()));
            data.readTeleportCountdownFromNbt(packet.tpCountdownTag != null ? packet.tpCountdownTag : new CompoundTag());
            return data;
        }
    }
}