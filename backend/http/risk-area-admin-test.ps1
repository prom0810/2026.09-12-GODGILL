# ─────────────────────────────────────────────────────────────────────
# 관리자 위험구역 API 자동 테스트 (PowerShell)
#   위험구역 등록·수정·해결 처리, 제보를 위험구역으로 등록(승인)·반려
#
# 준비: DB에 관리자 계정이 있어야 관리자 기능까지 확인한다 (db/v3/13_users_admin_20261123.sql 적용 후).
#   UPDATE users SET is_admin = TRUE WHERE email = '관리자이메일';
#
# 실행 방법 (백엔드를 먼저 실행해 둔 상태에서, backend 폴더 기준):
#   powershell -ExecutionPolicy Bypass -File .\http\risk-area-admin-test.ps1 -AdminEmail admin@test.com -AdminPassword 1234
#   (관리자 정보를 빼면 일반 사용자 거부(403)·토큰 없음(401)만 확인한다)
#
# 매 실행마다 테스트 계정 1개와 제보 2건이 DB에 남는다.
# 테스트로 만든 위험구역은 마지막에 해결(RESOLVED) 처리해서 실제 경로 점수·알림에는 남지 않게 한다.
# ─────────────────────────────────────────────────────────────────────

param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$AdminEmail = "",
    [string]$AdminPassword = ""
)


$ErrorActionPreference = "Stop"
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}

Add-Type -AssemblyName System.Net.Http
$client = New-Object System.Net.Http.HttpClient
$client.Timeout = [TimeSpan]::FromSeconds(60)

$Run = Get-Random -Minimum 1000 -Maximum 9999
$script:passCount = 0
$script:failCount = 0

# ── 테스트용 이미지 ─────────────────────────────────────────────────────
# 1x1 픽셀 PNG (실제로 열리는 이미지)
$PngBytes = [Convert]::FromBase64String(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
# 이미지가 아닌 파일 (확장자와 Content-Type만 jpg로 위장)
$FakeBytes = [System.Text.Encoding]::UTF8.GetBytes("this is not an image")

# ── 응답 정리 ───────────────────────────────────────────────────────────
function Read-Response($response) {
    $bytes = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
    $text = [System.Text.Encoding]::UTF8.GetString($bytes)
    $parsed = $null
    try { $parsed = $text | ConvertFrom-Json } catch {}
    return [pscustomobject]@{
        Status = [int]$response.StatusCode
        Body   = $parsed
        Raw    = $text
    }
}

# ── JSON 요청 ───────────────────────────────────────────────────────────
function Send-Api {
    param([string]$Method, [string]$Path, $Body = $null, [string]$Token = $null)
    $request = New-Object System.Net.Http.HttpRequestMessage(
        (New-Object System.Net.Http.HttpMethod($Method)), "$BaseUrl$Path")
    if ($Token) {
        $request.Headers.Authorization =
            New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", $Token)
    }
    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Depth 5
        $request.Content = New-Object System.Net.Http.StringContent(
            $json, [System.Text.Encoding]::UTF8, "application/json")
    }
    return Read-Response ($client.SendAsync($request).GetAwaiter().GetResult())
}

# ── multipart/form-data 요청 ────────────────────────────────────────────
# $Fields: 텍스트 필드 (hashtable)
# $Files : @( @{ Name="images"; FileName="a.png"; ContentType="image/png"; Bytes=[byte[]] }, ... )
function Send-Multipart {
    param([string]$Method, [string]$Path, $Fields = @{}, $Files = @(), [string]$Token = $null)
    $request = New-Object System.Net.Http.HttpRequestMessage(
        (New-Object System.Net.Http.HttpMethod($Method)), "$BaseUrl$Path")
    if ($Token) {
        $request.Headers.Authorization =
            New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", $Token)
    }
    $content = New-Object System.Net.Http.MultipartFormDataContent
    foreach ($key in $Fields.Keys) {
        $part = New-Object System.Net.Http.StringContent([string]$Fields[$key], [System.Text.Encoding]::UTF8)
        $part.Headers.ContentType = $null
        $content.Add($part, $key)
    }
    foreach ($f in $Files) {
        $part = New-Object System.Net.Http.ByteArrayContent(,[byte[]]$f.Bytes)
        $part.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::Parse($f.ContentType)
        $content.Add($part, $f.Name, $f.FileName)
    }
    $request.Content = $content
    return Read-Response ($client.SendAsync($request).GetAwaiter().GetResult())
}

# ── URL로 파일 내려받기 (인증 헤더 없이) ─────────────────────────────────
function Get-Url([string]$Url) {
    $response = $client.GetAsync($Url).GetAwaiter().GetResult()
    $bytes = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
    return [pscustomobject]@{ Status = [int]$response.StatusCode; Bytes = $bytes }
}

function Test-SameBytes([byte[]]$a, [byte[]]$b) {
    if ($a.Length -ne $b.Length) { return $false }
    for ($i = 0; $i -lt $a.Length; $i++) { if ($a[$i] -ne $b[$i]) { return $false } }
    return $true
}

function Png([string]$FileName = "photo.png") {
    return @{ Name = "images"; FileName = $FileName; ContentType = "image/png"; Bytes = $PngBytes }
}

# ── 결과 판정 ───────────────────────────────────────────────────────────
function Test-Case {
    param([string]$Name, $Result, [int]$Expected, [scriptblock]$Extra = $null)
    $ok = ($Result.Status -eq $Expected)
    $reason = ""
    if ($ok -and $Extra) {
        $check = & $Extra $Result
        if ($check -ne $true) { $ok = $false; $reason = [string]$check }
    }
    $message = ""
    if ($Result.Body -and $Result.Body.message) { $message = " - " + $Result.Body.message }

    if ($ok) {
        $script:passCount++
        Write-Host "[PASS] " -ForegroundColor Green -NoNewline
        Write-Host "$Name (HTTP $($Result.Status))$message"
    } else {
        $script:failCount++
        Write-Host "[FAIL] " -ForegroundColor Red -NoNewline
        Write-Host "$Name"
        Write-Host "       기대: HTTP $Expected / 실제: HTTP $($Result.Status)" -ForegroundColor Yellow
        if ($reason) { Write-Host "       이유: $reason" -ForegroundColor Yellow }
        if ($Result.Raw) { Write-Host "       응답: $($Result.Raw)" -ForegroundColor DarkGray }
    }
}

function Get-Token($Result) {
    if ($Result.Body -and $Result.Body.data) { return $Result.Body.data.accessToken }
    return $null
}

function Copy-Fields($Fields) {
    $copy = [ordered]@{}
    foreach ($key in $Fields.Keys) { $copy[$key] = $Fields[$key] }
    return $copy
}

function Image-Count($Result) {
    return @($Result.Body.data.images | Where-Object { $_ }).Count
}

# ── 서버 연결 확인 ─────────────────────────────────────────────────────
Write-Host ""
Write-Host "대상 서버: $BaseUrl   (실행 번호: $Run)" -ForegroundColor Cyan
try {
    $null = Send-Api -Method "POST" -Path "/api/auth/login" -Body @{ email = ""; password = "" }
} catch {
    Write-Host "서버에 연결할 수 없습니다. 백엔드(SafewalkApplication)가 실행 중인지 확인하세요." -ForegroundColor Red
    exit 1
}
Write-Host ""


function Area-Ids($Result) {
    return @($Result.Body.data | ForEach-Object { $_.riskAreaId })
}

$reportFields = [ordered]@{
    riskType    = "DARK_ROAD"
    lat         = "36.8105"
    lng         = "127.1488"
    address     = "천안역 동부광장 인근"
    description = "관리자 테스트용 제보 ($Run)"
}

# ── 준비: 일반 사용자와 제보 2건 ───────────────────────────────────────
$r = Send-Api -Method "POST" -Path "/api/auth/signup" -Body ([ordered]@{
    email = "areauser$Run@test.com"; password = "1234"; name = "일반사용자"
    phone = "010-6600-$Run"; userType = "ADULT"
})
Test-Case "0-1. 일반 사용자 가입 (admin=false)" $r 200 {
    param($res) if ($res.Body.data.admin -eq $false) { $true } else { "admin: $($res.Body.data.admin)" }
}
$userToken = Get-Token $r
if (-not $userToken) {
    Write-Host "테스트 계정을 만들지 못해 중단합니다." -ForegroundColor Red
    exit 1
}
$r = Send-Multipart -Method "POST" -Path "/api/risk-reports" -Token $userToken -Fields $reportFields
Test-Case "0-2. 승인할 제보 작성" $r 200
$approveReportId = $r.Body.data.reportId
$rejectFields = Copy-Fields $reportFields
$rejectFields["riskType"] = "OTHER"
$r = Send-Multipart -Method "POST" -Path "/api/risk-reports" -Token $userToken -Fields $rejectFields
Test-Case "0-3. 반려할 제보 작성" $r 200
$rejectReportId = $r.Body.data.reportId

$r = Send-Api -Method "GET" -Path "/api/users/me" -Token $userToken
Test-Case "0-4. 내 정보에 admin=false" $r 200 {
    param($res) if ($res.Body.data.admin -eq $false) { $true } else { "admin: $($res.Body.data.admin)" }
}

# ── 일반 사용자·토큰 없음 거부 ──────────────────────────────────────────
$newArea = [ordered]@{ riskType = "DARK_ROAD"; lat = 36.8121; lng = 127.1502; radius = 120; riskScore = 0.6; description = "관리자 테스트 구역 ($Run)" }
$r = Send-Api -Method "GET" -Path "/api/admin/risk-areas" -Token $userToken
Test-Case "1. 일반 사용자가 관리자 목록 조회 → 403" $r 403
$r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Token $userToken -Body $newArea
Test-Case "2. 일반 사용자가 위험구역 등록 → 403" $r 403
$r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$approveReportId/approve" -Token $userToken -Body ([ordered]@{ radius = 150; riskScore = 0.6 })
Test-Case "3. 일반 사용자가 제보 승인 → 403" $r 403
$r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Body $newArea
Test-Case "4. 토큰 없이 위험구역 등록 → 401" $r 401
$r = Send-Api -Method "GET" -Path "/api/risk-areas"
Test-Case "5. 공개 위험구역 목록은 토큰 없이 조회, 모두 ACTIVE" $r 200 {
    param($res)
    $bad = @($res.Body.data | Where-Object { $_.status -ne "ACTIVE" })
    if ($bad.Count -gt 0) { return "ACTIVE가 아닌 구역: $($bad.riskAreaId -join ', ')" }
    $true
}

if (-not $AdminEmail) {
    Write-Host ""
    Write-Host "(관리자 기능 확인 건너뜀: -AdminEmail, -AdminPassword를 주면 등록·수정·승인까지 확인합니다)" -ForegroundColor DarkGray
} else {
    # ── 관리자 ───────────────────────────────────────────────────────────
    $r = Send-Api -Method "POST" -Path "/api/auth/login" -Body ([ordered]@{ email = $AdminEmail; password = $AdminPassword })
    Test-Case "6. 관리자 로그인 (admin=true)" $r 200 {
        param($res) if ($res.Body.data.admin -eq $true) { $true } else { "admin: $($res.Body.data.admin) → DB에서 is_admin을 켰는지 확인" }
    }
    $adminToken = Get-Token $r
    $createdAreaIds = @()

    $r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Token $adminToken -Body $newArea
    Test-Case "7. 위험구역 등록 (PUBLIC_DATA, ACTIVE)" $r 200 {
        param($res)
        $d = $res.Body.data
        if ($d.source -ne "PUBLIC_DATA" -or $d.status -ne "ACTIVE") { return "source $($d.source), status $($d.status)" }
        $true
    }
    $areaId = $r.Body.data.riskAreaId
    if ($areaId) { $createdAreaIds += $areaId }

    $bad = Copy-Fields $newArea; $bad["radius"] = 5
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Token $adminToken -Body $bad
    Test-Case "8. 반경 5m → 400" $r 400
    $bad = Copy-Fields $newArea; $bad["riskScore"] = 1.5
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Token $adminToken -Body $bad
    Test-Case "9. 위험 점수 1.5 → 400" $r 400
    $bad = Copy-Fields $newArea; $bad["riskType"] = "UNKNOWN"
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-areas" -Token $adminToken -Body $bad
    Test-Case "10. 잘못된 위험 유형 → 400" $r 400

    $r = Send-Api -Method "GET" -Path "/api/risk-areas"
    Test-Case "11. 공개 목록에 새 구역이 보임" $r 200 {
        param($res) if ((Area-Ids $res) -contains $areaId) { $true } else { "새 구역 $areaId 없음" }
    }

    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$areaId" -Token $adminToken -Body ([ordered]@{ radius = 200; description = "수정된 설명" })
    Test-Case "12. 반경·설명 수정 (나머지는 그대로)" $r 200 {
        param($res)
        $d = $res.Body.data
        if ($d.radius -ne 200 -or $d.description -ne "수정된 설명" -or $d.riskScore -ne 0.6) { return "radius $($d.radius), riskScore $($d.riskScore), description $($d.description)" }
        if (-not $d.updatedAt) { return "updatedAt 없음" }
        $true
    }
    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$areaId" -Token $adminToken -Body ([ordered]@{ lat = 36.9 })
    Test-Case "13. lat만 보냄 → 400" $r 400
    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$areaId" -Token $adminToken -Body ([ordered]@{ status = "DELETED" })
    Test-Case "14. 잘못된 상태 → 400" $r 400
    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/999999999" -Token $adminToken -Body ([ordered]@{ status = "RESOLVED" })
    Test-Case "15. 없는 구역 → 404" $r 404

    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$areaId" -Token $adminToken -Body ([ordered]@{ status = "RESOLVED" })
    Test-Case "16. 해결 처리 (RESOLVED)" $r 200 {
        param($res) if ($res.Body.data.status -eq "RESOLVED") { $true } else { "status: $($res.Body.data.status)" }
    }
    $r = Send-Api -Method "GET" -Path "/api/risk-areas"
    Test-Case "17. 해결된 구역은 공개 목록에서 빠짐" $r 200 {
        param($res) if ((Area-Ids $res) -notcontains $areaId) { $true } else { "구역 $areaId 가 아직 있음" }
    }
    $r = Send-Api -Method "GET" -Path "/api/admin/risk-areas" -Token $adminToken
    Test-Case "18. 관리자 목록에는 해결된 구역도 보임" $r 200 {
        param($res)
        $a = @($res.Body.data) | Where-Object { $_.riskAreaId -eq $areaId }
        if ($a.status -eq "RESOLVED") { $true } else { "구역 $areaId 상태: $($a.status)" }
    }
    $r = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$areaId" -Token $adminToken -Body ([ordered]@{ status = "ACTIVE" })
    Test-Case "19. 다시 사용 (ACTIVE)" $r 200 {
        param($res) if ($res.Body.data.status -eq "ACTIVE") { $true } else { "status: $($res.Body.data.status)" }
    }

    # ── 제보 승인·반려 ──────────────────────────────────────────────────
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$approveReportId/approve" -Token $adminToken -Body ([ordered]@{ radius = 150 })
    Test-Case "20. 위험 점수 없이 승인 → 400" $r 400
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$approveReportId/approve" -Token $adminToken -Body ([ordered]@{ radius = 150; riskScore = 0.6 })
    Test-Case "21. 제보를 위험구역으로 등록 (제보 위치·유형·내용 사용)" $r 200 {
        param($res)
        $a = $res.Body.data.riskArea
        $rep = $res.Body.data.report
        if ($a.source -ne "USER_REPORT" -or $a.riskType -ne "DARK_ROAD") { return "source $($a.source), riskType $($a.riskType)" }
        if ([math]::Abs($a.lat - 36.8105) -gt 0.00001) { return "lat: $($a.lat)" }
        if ($a.description -ne $reportFields["description"]) { return "description: $($a.description)" }
        if ($rep.status -ne "APPROVED") { return "제보 상태: $($rep.status)" }
        $true
    }
    if ($r.Body.data.riskArea.riskAreaId) { $createdAreaIds += $r.Body.data.riskArea.riskAreaId }

    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$approveReportId/approve" -Token $adminToken -Body ([ordered]@{ radius = 150; riskScore = 0.6 })
    Test-Case "22. 이미 등록된 제보 다시 승인 → 409" $r 409
    $r = Send-Api -Method "GET" -Path "/api/risk-reports/$approveReportId" -Token $userToken
    Test-Case "23. 제보자가 보면 '지도 반영'(APPROVED)" $r 200 {
        param($res) if ($res.Body.data.status -eq "APPROVED") { $true } else { "status: $($res.Body.data.status)" }
    }

    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$rejectReportId/reject" -Token $adminToken -Body ([ordered]@{ reason = " 중복 제보 " })
    Test-Case "24. 제보 반려 (사유: 중복 제보)" $r 200 {
        param($res)
        if ($res.Body.data.status -ne "REJECTED") { return "status: $($res.Body.data.status)" }
        if ($res.Body.data.rejectReason -ne "중복 제보") { return "rejectReason: $($res.Body.data.rejectReason)" }
        $true
    }
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$rejectReportId/reject" -Token $adminToken
    Test-Case "25. 이미 반려된 제보 다시 반려 → 409" $r 409
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/999999999/approve" -Token $adminToken -Body ([ordered]@{ radius = 150; riskScore = 0.6 })
    Test-Case "26. 없는 제보 승인 → 404" $r 404

    $r = Send-Api -Method "GET" -Path "/api/risk-reports/$rejectReportId" -Token $userToken
    Test-Case "27. 제보자는 반려 사유를 봄" $r 200 {
        param($res) if ($res.Body.data.rejectReason -eq "중복 제보") { $true } else { "rejectReason: $($res.Body.data.rejectReason)" }
    }
    $r = Send-Api -Method "POST" -Path "/api/admin/risk-reports/$rejectReportId/reject" -Token $adminToken -Body ([ordered]@{ reason = ("가" * 201) })
    Test-Case "28. 반려 사유 201자 → 400" $r 400
    $r = Send-Api -Method "GET" -Path "/api/admin/risk-reports?status=REJECTED&size=50" -Token $adminToken
    Test-Case "29. 관리자 반려 목록에 방금 반려한 제보" $r 200 {
        param($res)
        $found = @($res.Body.data.items | Where-Object { $_.reportId -eq $rejectReportId })
        if ($found.Count -eq 1) { $true } else { "목록에 없음 (items: $(@($res.Body.data.items).Count))" }
    }
    $r = Send-Api -Method "GET" -Path "/api/admin/risk-reports/summary" -Token $adminToken
    Test-Case "30. 관리자 상태별 개수" $r 200 {
        param($res) if ($res.Body.data.rejected -ge 1 -and $null -ne $res.Body.data.pending) { $true } else { "data: $($res.Body.data | ConvertTo-Json -Compress)" }
    }
    $r = Send-Api -Method "GET" -Path "/api/admin/risk-reports" -Token $userToken
    Test-Case "31. 일반 사용자가 관리자 제보 목록 → 403" $r 403
    $r = Send-Api -Method "GET" -Path "/api/risk-reports/me/summary" -Token $userToken
    Test-Case "32. 내 제보 상태별 개수 (반려 1건 이상)" $r 200 {
        param($res) if ($res.Body.data.rejected -ge 1) { $true } else { "data: $($res.Body.data | ConvertTo-Json -Compress)" }
    }

    # ── 정리: 테스트로 만든 구역은 해결 처리 (실제 경로·알림에 남지 않게) ──
    foreach ($id in $createdAreaIds) {
        $null = Send-Api -Method "PATCH" -Path "/api/admin/risk-areas/$id" -Token $adminToken -Body ([ordered]@{ status = "RESOLVED" })
    }
    Write-Host "       (테스트로 만든 위험구역 $($createdAreaIds -join ', ')번은 해결(RESOLVED) 처리했습니다)" -ForegroundColor DarkGray
}

# ── 요약 ──────────────────────────────────────────────────────────────
$total = $script:passCount + $script:failCount
Write-Host ""
if ($script:failCount -eq 0) {
    Write-Host "결과: $($total)개 중 $($script:passCount)개 통과 - 모두 통과했습니다." -ForegroundColor Green
} else {
    Write-Host "결과: $($total)개 중 $($script:passCount)개 통과, $($script:failCount)개 실패" -ForegroundColor Red
}
Write-Host ""

$client.Dispose()
if ($script:failCount -gt 0) { exit 1 }
