package com.safewalk.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.safewalk.emergency.EmergencyEvent;
import com.safewalk.emergency.EmergencyEventRepository;
import com.safewalk.emergency.EmergencyResponses;
import com.safewalk.emergency.EmergencyService;
import com.safewalk.emergency.EmergencyStatus;
import com.safewalk.route.Route;
import com.safewalk.route.RoutePoint;
import com.safewalk.route.RoutePointRepository;
import com.safewalk.route.RouteRepository;
import com.safewalk.route.RouteStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SharedJourneyServiceTest {
    @Mock GpsLogService gps;
    @Mock RedisGpsStore store;
    @Mock EmergencyEventRepository events;
    @Mock EmergencyService emergencies;
    @Mock RouteRepository routes;
    @Mock RoutePointRepository points;
    private SharedJourneyService service;

    @BeforeEach void setup() {
        service = new SharedJourneyService(gps, store, events, emergencies, routes, points);
    }

    @Test void permissionIsCheckedBeforeAnyRouteOrSharingLookup() {
        when(gps.latest(20L, 10L)).thenThrow(new LocationNotFoundException());
        assertThatThrownBy(() -> service.journey(20L, 10L)).isInstanceOf(LocationNotFoundException.class);
        verifyNoInteractions(store, events, routes, points);
    }

    @Test void sharingReturnsLatestPositionAndTheEntireActivePath() {
        GpsPoint fix = new GpsPoint(10L, "session", 36.81, 127.14, Instant.now(), 5.0);
        when(gps.latest(20L, 10L)).thenReturn(fix);
        when(store.hasActiveSession(10L)).thenReturn(true);
        activePath();
        var result = service.journey(20L, 10L);
        assertThat(result.sharing()).isTrue();
        assertThat(result.location()).isEqualTo(fix);
        assertThat(result.route().routeId()).isEqualTo(100L);
        assertThat(result.route().points()).hasSize(3);
        assertThat(result.route().points().get(1).lng()).isEqualTo(127.141);
        assertThat(result.route().points().get(0).name()).isEqualTo("출발");
        assertThat(result.route().points().get(2).name()).isEqualTo("도착");
    }

    @Test void sharingStoppedHidesBothResidualLocationAndRoute() {
        when(gps.latest(20L, 10L)).thenReturn(new GpsPoint(10L, "old", 36.8, 127.1, Instant.now(), 5.0));
        var result = service.journey(20L, 10L);
        assertThat(result.sharing()).isFalse();
        assertThat(result.location()).isNull();
        assertThat(result.route()).isNull();
        verifyNoInteractions(routes, points);
    }

    @Test void activeSosAlsoSharesRouteWhenNormalSharingIsOff() {
        when(events.findFirstByUser_UserIdAndStatusInOrderByOccurredAtDesc(
                10L, EmergencyEventRepository.OPEN_STATUSES)).thenReturn(Optional.of(mock(EmergencyEvent.class)));
        activePath();
        assertThat(service.journey(20L, 10L).route().points()).hasSize(3);
    }

    @Test void noActiveGuidanceDoesNotInventARoute() {
        when(store.hasActiveSession(10L)).thenReturn(true);
        var result = service.journey(20L, 10L);
        assertThat(result.sharing()).isTrue();
        assertThat(result.route()).isNull();
        verifyNoInteractions(points);
    }

    @Test void emergencyWithoutLocationConsentCannotRevealRoute() {
        var detail = mock(EmergencyResponses.Detail.class);
        when(emergencies.get(20L, 7L)).thenReturn(detail);
        assertThatThrownBy(() -> service.emergencyRoute(20L, 7L)).isInstanceOf(LocationNotFoundException.class);
        verifyNoInteractions(routes, points);
    }

    @Test void endedEmergencyCannotRevealANewJourney() {
        var detail = mock(EmergencyResponses.Detail.class);
        when(emergencies.get(20L, 7L)).thenReturn(detail);
        when(detail.canViewLocation()).thenReturn(true);
        when(detail.status()).thenReturn(EmergencyStatus.RESOLVED);
        assertThat(service.emergencyRoute(20L, 7L)).isNull();
        verifyNoInteractions(routes, points);
    }

    @Test void emergencySharesTheWardRouteRatherThanGuardianRoute() {
        var detail = mock(EmergencyResponses.Detail.class);
        when(emergencies.get(20L, 7L)).thenReturn(detail);
        when(detail.canViewLocation()).thenReturn(true);
        when(detail.status()).thenReturn(EmergencyStatus.OCCURRED);
        when(detail.userId()).thenReturn(10L);
        activePath();
        assertThat(service.emergencyRoute(20L, 7L).routeId()).isEqualTo(100L);
        verify(routes, never()).findByUser_UserIdAndStatusOrderByCreatedAtDesc(20L, RouteStatus.IN_PROGRESS);
    }

    private void activePath() {
        Route route = mock(Route.class);
        when(route.getRouteId()).thenReturn(100L);
        when(routes.findByUser_UserIdAndStatusOrderByCreatedAtDesc(10L, RouteStatus.IN_PROGRESS)).thenReturn(List.of(route));
        var path = List.of(point(0, "출발", 36.81, 127.14),
                point(1, null, 36.811, 127.141), point(2, "도착", 36.812, 127.14));
        when(points.findByRoute_RouteIdOrderBySeqAsc(100L)).thenReturn(path);
    }

    private RoutePoint point(int seq, String name, double lat, double lng) {
        RoutePoint point = mock(RoutePoint.class);
        when(point.getSeq()).thenReturn(seq);
        when(point.getName()).thenReturn(name);
        when(point.getLat()).thenReturn(lat);
        when(point.getLng()).thenReturn(lng);
        return point;
    }
}
