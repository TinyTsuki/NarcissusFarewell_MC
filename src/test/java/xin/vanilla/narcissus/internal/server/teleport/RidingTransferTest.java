package xin.vanilla.narcissus.internal.server.teleport;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

public final class RidingTransferTest {
    private static final class Rider {
        final List<Rider> passengers = new ArrayList<>();
        Rider vehicle;
        boolean online = true;
        boolean moved;

        void ride(Rider parent) {
            vehicle = parent;
            parent.passengers.add(this);
        }
    }

    private final Rider vehicle = new Rider();
    private final Rider player = new Rider();
    private final Rider other = new Rider();
    private int payments;
    private int moves;
    private int detaches;
    private BooleanSupplier payment = () -> true;
    private Rider failMove;
    private Rider failMount;
    private boolean disconnect;

    public RidingTransferTest() {
        player.ride(vehicle);
        other.ride(vehicle);
    }

    private boolean transfer() {
        return RidingTransfer.transfer(vehicle, player, new RidingTransfer.Backend<Rider>() {
            public List<Rider> passengers(Rider rider) {
                return rider.passengers;
            }

            public Rider vehicle(Rider rider) {
                return rider.vehicle;
            }

            public boolean beforeDetach() {
                payments++;
                return payment.getAsBoolean();
            }

            public void detach(Rider rider) {
                detaches++;
                if (rider.vehicle != null) rider.vehicle.passengers.remove(rider);
                rider.vehicle = null;
            }

            public Rider move(Rider rider) {
                moves++;
                if (rider == failMove) return null;
                rider.moved = true;
                if (disconnect && rider == vehicle) player.online = false;
                return rider;
            }

            public boolean alive(Rider rider) {
                return rider != null && rider.online;
            }

            public boolean atDestination(Rider rider) {
                return rider.moved;
            }

            public boolean sameWorld(Rider a, Rider b) {
                return a.moved == b.moved;
            }

            public boolean attach(Rider rider, Rider parent) {
                if (rider == failMount) return false;
                rider.ride(parent);
                return true;
            }
        });
    }

    @Test
    public void stalePassengerPreventsCharge() {
        other.vehicle = null;
        assertFalse(transfer());
        assertEquals(0, payments);
        assertEquals(0, detaches);
    }

    @Test
    public void playerMissingFromGraphPreventsCharge() {
        vehicle.passengers.remove(player);
        assertFalse(transfer());
        assertEquals(0, payments);
        assertEquals(0, moves);
    }

    @Test
    public void rejectedPaymentLeavesRidersAttached() {
        payment = () -> false;
        assertFalse(transfer());
        assertEquals(1, payments);
        assertEquals(0, detaches);
        assertSame(vehicle, player.vehicle);
    }

    @Test
    public void disconnectDuringPaymentPreventsDetach() {
        payment = () -> {
            player.online = false;
            return true;
        };
        assertFalse(transfer());
        assertEquals(0, detaches);
        assertEquals(0, moves);
        assertEquals(1, payments);
    }

    @Test
    public void rideChangedDuringPaymentIsNotOverwritten() {
        Rider replacement = new Rider();
        payment = () -> {
            vehicle.passengers.remove(other);
            other.ride(replacement);
            return true;
        };
        assertFalse(transfer());
        assertEquals(0, detaches);
        assertSame(replacement, other.vehicle);
        assertSame(vehicle, player.vehicle);
    }

    @Test
    public void disconnectAfterVehicleMoveDoesNotMovePlayer() {
        disconnect = true;
        assertFalse(transfer());
        assertTrue(vehicle.moved);
        assertFalse(player.moved);
        assertNull(player.vehicle);
        assertEquals(1, payments);
    }

    @Test
    public void partialVehicleMoveOnlyRestoresSameWorldRiders() {
        failMove = other;
        assertFalse(transfer());
        assertTrue(vehicle.moved);
        assertFalse(player.moved);
        assertFalse(other.moved);
        assertNull(player.vehicle);
        assertNull(other.vehicle);
        assertEquals(1, payments);
    }

    @Test
    public void failedReattachDoesNotReportArrivalOrMoveTwice() {
        failMount = player;
        assertFalse(transfer());
        assertTrue(player.moved);
        assertNull(player.vehicle);
        assertEquals(3, moves);
        assertEquals(1, payments);
    }

    @Test
    public void completeTransferPreservesRiderOrder() {
        assertTrue(transfer());
        assertEquals(1, payments);
        assertEquals(3, moves);
        assertSame(player, vehicle.passengers.get(0));
        assertSame(other, vehicle.passengers.get(1));
    }
}
