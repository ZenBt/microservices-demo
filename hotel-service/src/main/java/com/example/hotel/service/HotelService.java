package com.example.hotel.service;

import com.example.hotel.model.Hotel;
import com.example.hotel.model.Room;
import com.example.hotel.model.RoomReservationLock;
import com.example.hotel.repo.HotelRepository;
import com.example.hotel.repo.RoomRepository;
import com.example.hotel.repo.RoomReservationLockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

@Service
public class HotelService {

    private final HotelRepository hotelRepository;
    private final RoomRepository roomRepository;
    private final RoomReservationLockRepository lockRepository;

    public HotelService(
            HotelRepository hotelRepository,
            RoomRepository roomRepository,
            RoomReservationLockRepository lockRepository
    ) {
        this.hotelRepository = hotelRepository;
        this.roomRepository = roomRepository;
        this.lockRepository = lockRepository;
    }

    /* ============================
       Hotels (CRUD)
       ============================ */

    public List<Hotel> listHotels() {
        return hotelRepository.findAll();
    }

    public Optional<Hotel> getHotel(Long id) {
        return hotelRepository.findById(id);
    }

    public Hotel saveHotel(Hotel hotel) {
        return hotelRepository.save(hotel);
    }

    public void deleteHotel(Long id) {
        hotelRepository.deleteById(id);
    }

    /* ============================
       Rooms (CRUD)
       ============================ */

    public List<Room> listRooms() {
        return roomRepository.findAll();
    }

    public Optional<Room> getRoom(Long id) {
        return roomRepository.findById(id);
    }

    public Room saveRoom(Room room) {
        return roomRepository.save(room);
    }

    public void deleteRoom(Long id) {
        roomRepository.deleteById(id);
    }

    /* ============================
       Availability / Reservation
       ============================ */

    @Transactional
    public RoomReservationLock holdRoom(
            String requestId,
            Long roomId,
            LocalDate startDate,
            LocalDate endDate
    ) {
        return lockRepository.findByRequestId(requestId)
                .orElseGet(() -> createHold(requestId, roomId, startDate, endDate));
    }

    private RoomReservationLock createHold(
            String requestId,
            Long roomId,
            LocalDate startDate,
            LocalDate endDate
    ) {
        ensureRoomAvailable(roomId, startDate, endDate);

        RoomReservationLock lock = new RoomReservationLock();
        lock.setRequestId(requestId);
        lock.setRoomId(roomId);
        lock.setStartDate(startDate);
        lock.setEndDate(endDate);
        lock.setStatus(RoomReservationLock.Status.HELD);

        return lockRepository.save(lock);
    }

    @Transactional
    public RoomReservationLock confirmHold(String requestId) {
        RoomReservationLock lock = getLockOrThrow(requestId);

        return switch (lock.getStatus()) {
            case CONFIRMED -> lock; // идемпотентность
            case RELEASED -> throw new IllegalStateException("Hold already released");
            case HELD -> confirm(lock);
        };
    }

    private RoomReservationLock confirm(RoomReservationLock lock) {
        lock.setStatus(RoomReservationLock.Status.CONFIRMED);

        roomRepository.findById(lock.getRoomId())
                .ifPresent(room -> {
                    room.setTimesBooked(room.getTimesBooked() + 1);
                    roomRepository.save(room);
                });

        return lockRepository.save(lock);
    }

    @Transactional
    public RoomReservationLock releaseHold(String requestId) {
        RoomReservationLock lock = getLockOrThrow(requestId);

        return switch (lock.getStatus()) {
            case RELEASED, CONFIRMED -> lock; // идемпотентность
            case HELD -> release(lock);
        };
    }

    private RoomReservationLock release(RoomReservationLock lock) {
        lock.setStatus(RoomReservationLock.Status.RELEASED);
        return lockRepository.save(lock);
    }

    /* ============================
       Internal helpers
       ============================ */

    private RoomReservationLock getLockOrThrow(String requestId) {
        return lockRepository.findByRequestId(requestId)
                .orElseThrow(() ->
                        new IllegalStateException("Reservation lock not found: " + requestId));
    }

    private void ensureRoomAvailable(
            Long roomId,
            LocalDate startDate,
            LocalDate endDate
    ) {
        List<RoomReservationLock> conflicts =
                lockRepository.findByRoomIdAndStatusInAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                        roomId,
                        EnumSet.of(
                                RoomReservationLock.Status.HELD,
                                RoomReservationLock.Status.CONFIRMED
                        ),
                        endDate,
                        startDate
                );

        if (!conflicts.isEmpty()) {
            throw new IllegalStateException(
                    "Room " + roomId + " is not available for given dates"
            );
        }
    }
}
