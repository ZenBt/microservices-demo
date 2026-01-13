package com.example.hotel;

import java.time.LocalDate;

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
class HotelAvailabilityLifecycleIntegrationTest {

    @Autowired
    private HotelRepository hotelRepository;

    @Autowired
    private HotelService hotelService;

    /* ============================
       Happy-path lifecycle
       ============================ */

    @Test
    void holdConfirmRelease_flowIsIdempotent() {
        Room room = createRoom("101");

        String requestId = "req-1";
        LocalDate start = LocalDate.now();
        LocalDate end = start.plusDays(2);

        RoomReservationLock firstHold =
                hotelService.holdRoom(requestId, room.getId(), start, end);

        RoomReservationLock secondHold =
                hotelService.holdRoom(requestId, room.getId(), start, end);

        Assertions.assertEquals(firstHold.getId(), secondHold.getId());
        Assertions.assertEquals(RoomReservationLock.Status.HELD, secondHold.getStatus());

        RoomReservationLock firstConfirm =
                hotelService.confirmHold(requestId);

        RoomReservationLock secondConfirm =
                hotelService.confirmHold(requestId);

        Assertions.assertEquals(
                RoomReservationLock.Status.CONFIRMED,
                secondConfirm.getStatus()
        );
        Assertions.assertEquals(firstConfirm.getId(), secondConfirm.getId());

        // release после CONFIRMED — no-op
        RoomReservationLock afterRelease =
                hotelService.releaseHold(requestId);

        Assertions.assertEquals(
                RoomReservationLock.Status.CONFIRMED,
                afterRelease.getStatus()
        );
    }

    /* ============================
       Error transitions
       ============================ */

    @Test
    void confirmAfterRelease_shouldFail() {
        Room room = createRoom("102");

        String requestId = "req-2";

        hotelService.holdRoom(
                requestId,
                room.getId(),
                LocalDate.now(),
                LocalDate.now().plusDays(1)
        );
        hotelService.releaseHold(requestId);

        Assertions.assertThrows(
                IllegalStateException.class,
                () -> hotelService.confirmHold(requestId)
        );
    }

    @Test
    void releaseWithoutHold_shouldFail() {
        Assertions.assertThrows(
                IllegalStateException.class,
                () -> hotelService.releaseHold("missing-request")
        );
    }

    @Test
    void confirmWithoutHold_shouldFail() {
        Assertions.assertThrows(
                IllegalStateException.class,
                () -> hotelService.confirmHold("missing-request")
        );
    }

    /* ============================
       Date boundaries
       ============================ */

    @Test
    void adjacentDateRangesAreAllowed() {
        Room room = createRoom("103");

        LocalDate start1 = LocalDate.now();
        LocalDate end1 = start1.plusDays(1);

        LocalDate start2 = end1;
        LocalDate end2 = start2.plusDays(1);

        hotelService.holdRoom("req-a", room.getId(), start1, end1);

        RoomReservationLock second =
                hotelService.holdRoom("req-b", room.getId(), start2, end2);

        Assertions.assertEquals(
                RoomReservationLock.Status.HELD,
                second.getStatus()
        );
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
}
