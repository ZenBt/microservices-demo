package com.example.hotel;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import com.example.hotel.model.Hotel;
import com.example.hotel.model.Room;
import com.example.hotel.model.RoomReservationLock;
import com.example.hotel.repo.HotelRepository;
import com.example.hotel.service.HotelService;

@SpringBootTest
@Transactional
class HotelRoomReservationIntegrationTest {

    @Autowired
    private HotelRepository hotelRepository;

    @Autowired
    private HotelService hotelService;

    /* ============================
       Conflict & availability
       ============================ */

    @Test
    void overlappingDatesShouldRejectHold() {
        Room room = createRoom("101");

        LocalDate start = LocalDate.now();
        LocalDate end = start.plusDays(2);

        hotelService.holdRoom("req-a", room.getId(), start, end);

        Assertions.assertThrows(
                IllegalStateException.class,
                () -> hotelService.holdRoom(
                        "req-b",
                        room.getId(),
                        start.plusDays(1),
                        end.plusDays(1)
                )
        );
    }

    @Test
    void availableFlagDoesNotAffectDateOccupancy() {
        Room room = createRoom("102");
        room.setAvailable(false);
        hotelService.saveRoom(room);

        RoomReservationLock lock = hotelService.holdRoom(
                "req-c",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );

        Assertions.assertEquals(RoomReservationLock.Status.HELD, lock.getStatus());
    }

    /* ============================
       Idempotency
       ============================ */

    @Test
    void holdIsIdempotentByRequestId() {
        Room room = createRoom("103");

        RoomReservationLock first = hotelService.holdRoom(
                "req-idem",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );

        RoomReservationLock second = hotelService.holdRoom(
                "req-idem",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );

        Assertions.assertEquals(first.getId(), second.getId());
        Assertions.assertEquals(RoomReservationLock.Status.HELD, second.getStatus());
    }

    @Test
    void confirmIsIdempotent() {
        Room room = createRoom("104");

        hotelService.holdRoom(
                "req-confirm",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );

        RoomReservationLock firstConfirm =
                hotelService.confirmHold("req-confirm");

        RoomReservationLock secondConfirm =
                hotelService.confirmHold("req-confirm");

        Assertions.assertEquals(
                RoomReservationLock.Status.CONFIRMED,
                secondConfirm.getStatus()
        );
        Assertions.assertEquals(firstConfirm.getId(), secondConfirm.getId());
    }

    /* ============================
       Release behavior
       ============================ */

    @Test
    void releaseHeldLockChangesStatus() {
        Room room = createRoom("105");

        hotelService.holdRoom(
                "req-release",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );

        RoomReservationLock released =
                hotelService.releaseHold("req-release");

        Assertions.assertEquals(
                RoomReservationLock.Status.RELEASED,
                released.getStatus()
        );
    }

    @Test
    void releaseConfirmedLockIsIdempotentNoOp() {
        Room room = createRoom("106");

        hotelService.holdRoom(
                "req-release-confirmed",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );
        hotelService.confirmHold("req-release-confirmed");

        RoomReservationLock afterRelease =
                hotelService.releaseHold("req-release-confirmed");

        Assertions.assertEquals(
                RoomReservationLock.Status.CONFIRMED,
                afterRelease.getStatus()
        );
    }

    /* ============================
       Statistics
       ============================ */

    @Test
    void confirmIncrementsRoomBookingCounter() {
        Room room = createRoom("201");

        hotelService.holdRoom(
                "req-stats",
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );
        hotelService.confirmHold("req-stats");

        Room updated = hotelService.getRoom(room.getId()).orElseThrow();

        Assertions.assertEquals(1, updated.getTimesBooked());
    }

    @Test
    void popularRoomsAreSortedByTimesBookedDesc() {
        Room r1 = createRoom("301");
        Room r2 = createRoom("302");

        // r1 — 2 бронирования
        confirm(r1, "req-a1");
        confirm(r1, "req-a2");

        // r2 — 1 бронирование
        confirm(r2, "req-b1");

        List<Room> rooms = hotelService.listRooms();

        rooms.sort((a, b) ->
                Long.compare(b.getTimesBooked(), a.getTimesBooked())
        );

        Assertions.assertEquals(r1.getId(), rooms.get(0).getId());
        Assertions.assertEquals(r2.getId(), rooms.get(1).getId());
    }

    /* ============================
       Helpers
       ============================ */

    private Room createRoom(String number) {
        Hotel hotel = new Hotel();
        hotel.setName("Hotel");
        hotel.setCity("City");
        hotel = hotelRepository.save(hotel);

        Room room = new Room();
        room.setHotel(hotel);
        room.setNumber(number);
        room.setCapacity(2);

        return hotelService.saveRoom(room);
    }

    private void confirm(Room room, String requestId) {
        hotelService.holdRoom(
                requestId,
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );
        hotelService.confirmHold(requestId);
    }
}
