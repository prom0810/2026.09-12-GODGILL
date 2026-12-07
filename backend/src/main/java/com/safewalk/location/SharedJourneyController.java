package com.safewalk.location;

import com.safewalk.global.ApiResponse;
import com.safewalk.global.LoginUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SharedJourneyController {
    private final SharedJourneyService service;

    public SharedJourneyController(SharedJourneyService service) { this.service = service; }

    @GetMapping("/api/locations/users/{userId}/journey")
    public ApiResponse<SharedJourneyService.Journey> journey(@LoginUser Long viewerId, @PathVariable Long userId) {
        return ApiResponse.ok(service.journey(viewerId, userId));
    }

    @GetMapping("/api/emergencies/{emergencyId}/route")
    public ApiResponse<SharedJourneyService.SharedRoute> emergencyRoute(
            @LoginUser Long viewerId, @PathVariable Long emergencyId) {
        return ApiResponse.ok(service.emergencyRoute(viewerId, emergencyId));
    }
}
