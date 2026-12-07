package com.safewalk.location;

import com.safewalk.emergency.EmergencyEventRepository;
import com.safewalk.emergency.EmergencyService;
import com.safewalk.route.RoutePointRepository;
import com.safewalk.route.RouteRepository;
import com.safewalk.route.RouteStatus;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 위치 열람 권한으로 공유 중인 위치와 현재 안내 경로만 제공한다. */
@Service
public class SharedJourneyService {
    public record Point(int seq, String name, double lat, double lng) { }
    public record SharedRoute(Long routeId, List<Point> points) { }
    public record Journey(boolean sharing, GpsPoint location, SharedRoute route) { }

    private final GpsLogService gps;
    private final RedisGpsStore store;
    private final EmergencyEventRepository events;
    private final EmergencyService emergencies;
    private final RouteRepository routes;
    private final RoutePointRepository points;

    public SharedJourneyService(GpsLogService gps, RedisGpsStore store, EmergencyEventRepository events,
                                EmergencyService emergencies, RouteRepository routes, RoutePointRepository points) {
        this.gps = gps;
        this.store = store;
        this.events = events;
        this.emergencies = emergencies;
        this.routes = routes;
        this.points = points;
    }

    @Transactional(readOnly = true)
    public Journey journey(Long viewerId, Long userId) {
        // latest()가 연결 상태·위치 열람 동의를 검사한다. 검사 전에 경로를 조회하지 않는다.
        GpsPoint location = gps.latest(viewerId, userId);
        boolean sharing = store.hasActiveSession(userId)
                || events.findFirstByUser_UserIdAndStatusInOrderByOccurredAtDesc(
                        userId, EmergencyEventRepository.OPEN_STATUSES).isPresent();
        return new Journey(sharing, sharing ? location : null, sharing ? activeRoute(userId) : null);
    }

    @Transactional(readOnly = true)
    public SharedRoute emergencyRoute(Long viewerId, Long emergencyId) {
        var detail = emergencies.get(viewerId, emergencyId);
        if (!detail.canViewLocation()) throw new LocationNotFoundException();
        // 종료된 SOS로 현재의 다른 이동 경로를 열람할 수 없게 한다.
        return detail.status().isOpen() ? activeRoute(detail.userId()) : null;
    }

    private SharedRoute activeRoute(Long userId) {
        return routes.findByUser_UserIdAndStatusOrderByCreatedAtDesc(userId, RouteStatus.IN_PROGRESS)
                .stream().findFirst().map(route -> {
                    var path = points.findByRoute_RouteIdOrderBySeqAsc(route.getRouteId()).stream()
                            .map(p -> new Point(p.getSeq(), p.getName(), p.getLat(), p.getLng())).toList();
                    return path.size() < 2 ? null : new SharedRoute(route.getRouteId(), path);
                }).orElse(null);
    }
}
