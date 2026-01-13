package com.example.booking.service;

import com.example.booking.model.Booking;
import com.example.booking.repo.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final String CORRELATION_HEADER = "X-Correlation-Id";

    private final BookingRepository bookingRepository;
    private final WebClient webClient;
    private final int retries;
    private final Duration timeout;

    public BookingService(
            BookingRepository bookingRepository,
            WebClient.Builder webClientBuilder,
            @Value("${hotel.base-url}") String hotelBaseUrl,
            @Value("${hotel.timeout-ms}") int timeoutMs,
            @Value("${hotel.retries}") int retries
    ) {
        this.bookingRepository = bookingRepository;
        this.webClient = webClientBuilder.baseUrl(hotelBaseUrl).build();
        this.retries = retries;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    @Transactional
    public Booking createBooking(
            Long userId,
            Long roomId,
            LocalDate startDate,
            LocalDate endDate,
            String requestId
    ) {
        return bookingRepository.findByRequestId(requestId)
                .orElseGet(() -> processNewBooking(userId, roomId, startDate, endDate, requestId));
    }

    private Booking processNewBooking(
            Long userId,
            Long roomId,
            LocalDate startDate,
            LocalDate endDate,
            String requestId
    ) {
        String correlationId = UUID.randomUUID().toString();

        Booking booking = createPendingBooking(
                userId, roomId, startDate, endDate, requestId, correlationId
        );

        try {
            holdRoom(roomId, startDate, endDate, requestId, correlationId);
            confirmRoom(roomId, requestId, correlationId);

            booking.setStatus(Booking.Status.CONFIRMED);
            bookingRepository.save(booking);

            log.info("[{}] Booking CONFIRMED (id={})", correlationId, booking.getId());
        } catch (Exception ex) {
            log.warn("[{}] Booking failed, starting compensation: {}", correlationId, ex.toString());
            compensate(roomId, requestId, correlationId);

            booking.setStatus(Booking.Status.CANCELLED);
            bookingRepository.save(booking);

            log.info("[{}] Booking CANCELLED (id={})", correlationId, booking.getId());
        }

        return booking;
    }

    private Booking createPendingBooking(
            Long userId,
            Long roomId,
            LocalDate startDate,
            LocalDate endDate,
            String requestId,
            String correlationId
    ) {
        Booking booking = new Booking();
        booking.setUserId(userId);
        booking.setRoomId(roomId);
        booking.setStartDate(startDate);
        booking.setEndDate(endDate);
        booking.setRequestId(requestId);
        booking.setCorrelationId(correlationId);
        booking.setStatus(Booking.Status.PENDING);
        booking.setCreatedAt(OffsetDateTime.now());

        Booking saved = bookingRepository.save(booking);
        log.info("[{}] Booking PENDING created (id={})", correlationId, saved.getId());
        return saved;
    }

    private void holdRoom(
            Long roomId,
            LocalDate startDate,
            LocalDate endDate,
            String requestId,
            String correlationId
    ) {
        callHotel(
                "/rooms/" + roomId + "/hold",
                Map.of(
                        "requestId", requestId,
                        "startDate", startDate.toString(),
                        "endDate", endDate.toString()
                ),
                correlationId
        ).block(timeout);
    }

    private void confirmRoom(Long roomId, String requestId, String correlationId) {
        callHotel(
                "/rooms/" + roomId + "/confirm",
                Map.of("requestId", requestId),
                correlationId
        ).block(timeout);
    }

    private void compensate(Long roomId, String requestId, String correlationId) {
        try {
            callHotel(
                    "/rooms/" + roomId + "/release",
                    Map.of("requestId", requestId),
                    correlationId
            ).block(timeout);
        } catch (Exception ex) {
            log.error("[{}] Compensation failed: {}", correlationId, ex.toString());
        }
    }

    private Mono<String> callHotel(
            String path,
            Map<String, String> payload,
            String correlationId
    ) {
        return webClient.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header(CORRELATION_HEADER, correlationId)
                .bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .timeout(timeout)
                .retryWhen(Retry.backoff(retries, Duration.ofMillis(300))
                        .maxBackoff(Duration.ofSeconds(2)));
    }

    public record RoomView(Long id, String number, long timesBooked) {}

    public Mono<List<RoomView>> getRoomSuggestions() {
        return webClient.get()
                .uri("/hotels/rooms")
                .retrieve()
                .bodyToFlux(RoomView.class)
                .sort(Comparator
                        .comparingLong(RoomView::timesBooked)
                        .thenComparing(RoomView::id))
                .collectList();
    }
}
