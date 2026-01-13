package com.example.booking;

import com.example.booking.model.Booking;
import com.example.booking.repo.BookingRepository;
import com.example.booking.service.BookingService;
import com.example.booking.service.BookingService.RoomView;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfiguration;

import java.time.LocalDate;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ContextConfiguration(initializers = BookingServiceTests.WiremockInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingServiceTests {

    private static final LocalDate TODAY = LocalDate.now();
    private static final LocalDate TOMORROW = TODAY.plusDays(1);

    static class WiremockInitializer
            implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        static final WireMockServer WIREMOCK = new WireMockServer(0);

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            WIREMOCK.start();
            TestPropertyValues.of(
                    "hotel.base-url=http://localhost:" + WIREMOCK.port(),
                    "hotel.timeout-ms=500",
                    "hotel.retries=1"
            ).applyTo(context.getEnvironment());
        }
    }

    @Autowired
    BookingService bookingService;

    @Autowired
    BookingRepository bookingRepository;

    @BeforeEach
    void setUp() {
        WiremockInitializer.WIREMOCK.resetAll();
        bookingRepository.deleteAll();
    }

    @AfterAll
    void shutdown() {
        WiremockInitializer.WIREMOCK.stop();
    }


    @Test
    void createBooking_success_confirmed() {
        stubFor(post(urlPathMatching("/rooms/\\d+/hold"))
                .willReturn(okJson("{}")));
        stubFor(post(urlPathMatching("/rooms/\\d+/confirm"))
                .willReturn(okJson("{}")));

        Booking booking = bookingService.createBooking(
                1L, 10L, TODAY, TOMORROW, "req-success"
        );

        assertThat(booking.getStatus()).isEqualTo(Booking.Status.CONFIRMED);
        assertThat(bookingRepository.count()).isEqualTo(1);

        verify(1, postRequestedFor(urlMatching("/rooms/10/hold")));
        verify(1, postRequestedFor(urlMatching("/rooms/10/confirm")));
        verify(0, postRequestedFor(urlMatching("/rooms/10/release")));
    }


    @Test
    void createBooking_holdFailed_cancelledAndCompensated() {
        stubFor(post(urlPathMatching("/rooms/\\d+/hold"))
                .willReturn(serverError()));
        stubFor(post(urlPathMatching("/rooms/\\d+/release"))
                .willReturn(okJson("{}")));

        Booking booking = bookingService.createBooking(
                2L, 11L, TODAY, TOMORROW, "req-fail"
        );

        assertThat(booking.getStatus()).isEqualTo(Booking.Status.CANCELLED);

        verify(1, postRequestedFor(urlMatching("/rooms/11/hold")));
        verify(1, postRequestedFor(urlMatching("/rooms/11/release")));
        verify(0, postRequestedFor(urlMatching("/rooms/11/confirm")));
    }

    @Test
    void createBooking_confirmFailed_cancelledAndCompensated() {
        stubFor(post(urlPathMatching("/rooms/\\d+/hold"))
                .willReturn(okJson("{}")));
        stubFor(post(urlPathMatching("/rooms/\\d+/confirm"))
                .willReturn(serverError()));
        stubFor(post(urlPathMatching("/rooms/\\d+/release"))
                .willReturn(okJson("{}")));

        Booking booking = bookingService.createBooking(
                3L, 12L, TODAY, TOMORROW, "req-confirm-fail"
        );

        assertThat(booking.getStatus()).isEqualTo(Booking.Status.CANCELLED);

        verify(postRequestedFor(urlMatching("/rooms/12/hold")));
        verify(postRequestedFor(urlMatching("/rooms/12/confirm")));
        verify(postRequestedFor(urlMatching("/rooms/12/release")));
    }

    @Test
    void createBooking_timeout_cancelled() {
        stubFor(post(urlPathMatching("/rooms/\\d+/hold"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(2000)));
        stubFor(post(urlPathMatching("/rooms/\\d+/release"))
                .willReturn(okJson("{}")));

        Booking booking = bookingService.createBooking(
                4L, 13L, TODAY, TOMORROW, "req-timeout"
        );

        assertThat(booking.getStatus()).isEqualTo(Booking.Status.CANCELLED);

        verify(postRequestedFor(urlMatching("/rooms/13/hold")));
        verify(postRequestedFor(urlMatching("/rooms/13/release")));
    }


    @Test
    void createBooking_sameRequestId_returnsSameBooking_withoutRemoteCalls() {
        stubFor(post(urlPathMatching("/rooms/\\d+/hold"))
                .willReturn(okJson("{}")));
        stubFor(post(urlPathMatching("/rooms/\\d+/confirm"))
                .willReturn(okJson("{}")));

        Booking first = bookingService.createBooking(
                5L, 14L, TODAY, TOMORROW, "req-idem"
        );
        Booking second = bookingService.createBooking(
                5L, 14L, TODAY, TOMORROW, "req-idem"
        );

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(bookingRepository.count()).isEqualTo(1);

        // Remote calls executed only once
        verify(1, postRequestedFor(urlMatching("/rooms/14/hold")));
        verify(1, postRequestedFor(urlMatching("/rooms/14/confirm")));
    }


    @Test
    void getRoomSuggestions_sortedByTimesBookedThenId() {
        stubFor(get(urlEqualTo("/hotels/rooms"))
                .willReturn(okJson("""
                        [
                          {"id": 3, "number": "103", "timesBooked": 5},
                          {"id": 1, "number": "101", "timesBooked": 1},
                          {"id": 2, "number": "102", "timesBooked": 1}
                        ]
                        """)));

        List<RoomView> result = bookingService.getRoomSuggestions().block();

        assertThat(result)
                .extracting(RoomView::id)
                .containsExactly(1L, 2L, 3L);
    }
}
