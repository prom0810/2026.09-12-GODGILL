package com.safewalk.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.safewalk.auth.ForbiddenException;
import com.safewalk.user.User;
import com.safewalk.user.UserService;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RiskAreaAdminServiceTest {

    private static final Long ADMIN_ID = 1L;

    @Mock
    private RiskAreaRepository riskAreaRepository;
    @Mock
    private RiskReportRepository reportRepository;
    @Mock
    private RiskReportImageRepository imageRepository;
    @Mock
    private RiskReportImageService imageService;
    @Mock
    private UserService userService;

    private RiskAreaAdminService service;

    @BeforeEach
    void setUp() {
        service = new RiskAreaAdminService(riskAreaRepository, reportRepository, imageRepository, imageService,
                userService);
    }

    private User user(Long id, String name) {
        User user = new User(null, name, "u" + id + "@example.com", "password", "010-0000-000" + id);
        ReflectionTestUtils.setField(user, "userId", id);
        return user;
    }

    /** save()가 IDENTITY 키를 채워 돌려주는 것처럼 동작하게 한다 */
    private void saveAssignsId(long id) {
        when(riskAreaRepository.save(any(RiskArea.class))).thenAnswer(invocation -> {
            RiskArea area = invocation.getArgument(0);
            ReflectionTestUtils.setField(area, "riskAreaId", id);
            return area;
        });
    }

    private RiskReport pendingReport(long id) {
        RiskReport report = new RiskReport(user(7L, "제보자"), RiskType.DARK_ROAD, 36.8105, 127.1488,
                "천안역 동부광장", "가로등이 꺼져 있음", false);
        ReflectionTestUtils.setField(report, "reportId", id);
        return report;
    }

    @Test
    void nonAdminIsForbidden() {
        when(userService.getActiveAdmin(9L)).thenThrow(new ForbiddenException("관리자만 사용할 수 있는 기능입니다."));

        assertThatThrownBy(() -> service.create(9L, new RiskAreaAdminRequests.Create(
                "DARK_ROAD", 36.81, 127.15, 150.0, 0.6, null)))
                .isInstanceOf(ForbiddenException.class);
        verify(riskAreaRepository, never()).save(any());
    }

    @Test
    void createStoresPublicDataArea() {
        saveAssignsId(31L);

        RiskAreaResponse response = service.create(ADMIN_ID, new RiskAreaAdminRequests.Create(
                "어두운 길", 36.81, 127.15, 150.0, 0.6, "  골목 가로등 고장  "));

        assertThat(response.riskAreaId()).isEqualTo(31L);
        assertThat(response.riskType()).isEqualTo("DARK_ROAD");
        assertThat(response.source()).isEqualTo("PUBLIC_DATA");
        assertThat(response.status()).isEqualTo("ACTIVE");
        assertThat(response.description()).isEqualTo("골목 가로등 고장");
        verify(userService).getActiveAdmin(ADMIN_ID);
    }

    @Test
    void createRejectsOutOfRangeValues() {
        assertThatThrownBy(() -> service.create(ADMIN_ID, new RiskAreaAdminRequests.Create(
                "DARK_ROAD", 36.81, 127.15, 5.0, 0.6, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN_ID, new RiskAreaAdminRequests.Create(
                "DARK_ROAD", 36.81, 127.15, 150.0, 1.5, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN_ID, new RiskAreaAdminRequests.Create(
                "DARK_ROAD", 100.0, 127.15, 150.0, 0.6, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN_ID, new RiskAreaAdminRequests.Create(
                "UNKNOWN", 36.81, 127.15, 150.0, 0.6, null))).isInstanceOf(IllegalArgumentException.class);
        verify(riskAreaRepository, never()).save(any());
    }

    @Test
    void updateChangesOnlySentFieldsAndCanResolve() {
        RiskArea area = new RiskArea(RiskType.OTHER, RiskAreaSource.PUBLIC_DATA, 36.80, 127.14, 200, 0.5, "설명");
        ReflectionTestUtils.setField(area, "riskAreaId", 5L);
        when(riskAreaRepository.findById(5L)).thenReturn(Optional.of(area));

        RiskAreaResponse response = service.update(ADMIN_ID, 5L, new RiskAreaAdminRequests.Update(
                null, null, null, 120.0, null, null, "resolved"));

        assertThat(response.radius()).isEqualTo(120.0);
        assertThat(response.riskScore()).isEqualTo(0.5);
        assertThat(response.description()).isEqualTo("설명");
        assertThat(response.status()).isEqualTo("RESOLVED");
        assertThat(response.updatedAt()).isNotNull();
    }

    @Test
    void invalidUpdateChangesNothing() {
        RiskArea area = new RiskArea(RiskType.OTHER, RiskAreaSource.PUBLIC_DATA, 36.80, 127.14, 200, 0.5, "설명");
        when(riskAreaRepository.findById(5L)).thenReturn(Optional.of(area));

        assertThatThrownBy(() -> service.update(ADMIN_ID, 5L, new RiskAreaAdminRequests.Update(
                null, null, null, 120.0, null, null, "DELETED"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(area.getRadius()).isEqualTo(200.0);
    }

    @Test
    void updateUnknownAreaIsNotFound() {
        when(riskAreaRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(ADMIN_ID, 99L, new RiskAreaAdminRequests.Update(
                null, null, null, null, null, null, "RESOLVED"))).isInstanceOf(RiskAreaNotFoundException.class);
    }

    @Test
    void approveCreatesAreaAtReportLocationAndApprovesReport() {
        RiskReport report = pendingReport(41L);
        when(reportRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(report));
        when(imageRepository.findByReport_ReportIdOrderByImageIdAsc(41L)).thenReturn(List.of());
        when(imageService.toResponses(any())).thenReturn(List.of());
        saveAssignsId(32L);

        RiskAreaAdminRequests.Approved result = service.approve(ADMIN_ID, 41L,
                new RiskAreaAdminRequests.Approve(150.0, 0.6, null));

        assertThat(result.riskArea().riskAreaId()).isEqualTo(32L);
        assertThat(result.riskArea().source()).isEqualTo("USER_REPORT");
        assertThat(result.riskArea().riskType()).isEqualTo("DARK_ROAD");
        assertThat(result.riskArea().lat()).isEqualTo(36.8105);
        assertThat(result.riskArea().description()).isEqualTo("가로등이 꺼져 있음");
        assertThat(report.getStatus()).isEqualTo(ReportStatus.APPROVED);
        assertThat(report.getRiskAreaId()).isEqualTo(32L);
        assertThat(result.report().status()).isEqualTo("APPROVED");
    }

    @Test
    void alreadyProcessedReportIsConflict() {
        RiskReport report = pendingReport(41L);
        report.reject();
        when(reportRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(report));

        assertThatThrownBy(() -> service.approve(ADMIN_ID, 41L, new RiskAreaAdminRequests.Approve(150.0, 0.6, null)))
                .isInstanceOf(RiskReportStateException.class);
        assertThatThrownBy(() -> service.reject(ADMIN_ID, 41L)).isInstanceOf(RiskReportStateException.class);
        verify(riskAreaRepository, never()).save(any());
    }

    @Test
    void rejectMarksReportRejected() {
        RiskReport report = pendingReport(42L);
        when(reportRepository.findByIdForUpdate(42L)).thenReturn(Optional.of(report));
        when(imageRepository.findByReport_ReportIdOrderByImageIdAsc(42L)).thenReturn(List.of());
        when(imageService.toResponses(any())).thenReturn(List.of());

        RiskReportResponse response = service.reject(ADMIN_ID, 42L);

        assertThat(response.status()).isEqualTo("REJECTED");
        assertThat(report.getRiskAreaId()).isNull();
        assertThat(response.rejectReason()).isNull();
    }

    @Test
    void rejectStoresTrimmedReason() {
        RiskReport report = pendingReport(43L);
        when(reportRepository.findByIdForUpdate(43L)).thenReturn(Optional.of(report));
        when(imageRepository.findByReport_ReportIdOrderByImageIdAsc(43L)).thenReturn(List.of());
        when(imageService.toResponses(any())).thenReturn(List.of());

        RiskReportResponse response = service.reject(ADMIN_ID, 43L, new RiskAreaAdminRequests.Reject("  중복 제보 "));

        assertThat(report.getRejectReason()).isEqualTo("중복 제보");
        assertThat(response.rejectReason()).isEqualTo("중복 제보");
    }

    @Test
    void blankReasonIsStoredAsNoReason() {
        RiskReport report = pendingReport(44L);
        when(reportRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(report));
        when(imageRepository.findByReport_ReportIdOrderByImageIdAsc(44L)).thenReturn(List.of());
        when(imageService.toResponses(any())).thenReturn(List.of());

        service.reject(ADMIN_ID, 44L, new RiskAreaAdminRequests.Reject("   "));

        assertThat(report.getStatus()).isEqualTo(ReportStatus.REJECTED);
        assertThat(report.getRejectReason()).isNull();
    }

    @Test
    void tooLongReasonIsBadRequestAndReportUnchanged() {
        String reason = "가".repeat(201);

        assertThatThrownBy(() -> service.reject(ADMIN_ID, 45L, new RiskAreaAdminRequests.Reject(reason)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(reportRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void pendingListIsOldestFirstAndOtherStatusesNewestFirst() {
        RiskReport report = pendingReport(46L);
        when(reportRepository.findByStatusOrderByCreatedAtAscReportIdAsc(eq(ReportStatus.PENDING), any()))
                .thenReturn(new SliceImpl<>(List.of(report), PageRequest.of(0, 20), false));
        when(reportRepository.findByStatusOrderByCreatedAtDescReportIdDesc(eq(ReportStatus.REJECTED), any()))
                .thenReturn(new SliceImpl<>(List.of(), PageRequest.of(0, 20), false));
        when(imageRepository.findByReport_ReportIdOrderByImageIdAsc(46L)).thenReturn(List.of());
        when(imageService.toResponses(any())).thenReturn(List.of());

        RiskReportPageResponse pending = service.listReports(ADMIN_ID, null, 0, 20);
        RiskReportPageResponse rejected = service.listReports(ADMIN_ID, "rejected", 0, 20);

        assertThat(pending.items()).extracting(RiskReportResponse::reportId).containsExactly(46L);
        assertThat(rejected.items()).isEmpty();
    }

    @Test
    void listRejectsUnknownStatusAndBadPaging() {
        assertThatThrownBy(() -> service.listReports(ADMIN_ID, "DONE", 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.listReports(ADMIN_ID, "PENDING", 0, 51))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void summaryCountsEachStatus() {
        when(reportRepository.countByStatus(ReportStatus.PENDING)).thenReturn(3L);
        when(reportRepository.countByStatus(ReportStatus.APPROVED)).thenReturn(5L);
        when(reportRepository.countByStatus(ReportStatus.REJECTED)).thenReturn(1L);

        assertThat(service.summary(ADMIN_ID)).isEqualTo(new ReportStatusSummary(3, 5, 1));
    }
}
