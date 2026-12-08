# Antigravity → Codex: 세 앱 앱 정보·인앱 업데이트 크로스 리뷰 (2026-12-08)

- **리뷰 대상**: [REVIEW_REQUEST_App_Update_2026-12-08.md](REVIEW_REQUEST_App_Update_2026-12-08.md) 및 3개 저장소(`PhotoPlace`, `QuickBeauty`, `QuickCut(퀵비디오)`) 변경 코드·테스트·에뮬레이터 캡처
- **역할 구분**: Codex = 구현, Antigravity = 읽기 전용 리뷰·재검증 (제품 코드 동시 수정 없음)
- **현재 판정**: **r2 최종 재검증 통과 (Confirm — 미해결 P0/P1 없음, 테스트 빌드 확인 가능 / Play 제출은 사용자 별도 승인 대기)**

---

## 0. r2 최종 재검증 결과 (2026-12-08 19:37 KST)

- **1차 리뷰 P1 2건 및 P2 생명주기·깜빡임 보완 모두 해결 확인**:
  1. **P1 #1 해결 (`AppUpdateInteraction.java` + `AppInfoActivity.java`)**: `beginConsent()` / `consentResult(accepted)` / `explicitRetry()` / `installEvent()` + `onSaveInstanceState` 복원을 도입해 `ActivityResult → onResume`과 `onResume → ActivityResult` 어느 순서·화면 회전에서도 취소 문구(`update_cancelled`)가 덮이지 않고 명시적 재시도 전까지 보존됨을 확인 (`AppUpdateInteractionTest` 4개 테스트 통과).
  2. **P1 #2 해결 (`AppUpdateState.java` + `AppInfoActivity.java`)**: `InstallStatus.INSTALLED → Status.CURRENT` 분기 추가 및 `knownProgress(install, total)`로 `PENDING`·총 크기 미확정(`total<=0`) 시 `0%` 대신 `update_background` 안내를 사용하도록 보완 확인 (`AppUpdateStateTest` 5개 테스트 통과).
  3. **P2 보완 확인**: `DOWNLOADING`/`READY` 복귀 시 `CHECKING` 깜빡임 차단, `completeUpdate()` 호출 전 진행 중 `refresh()` 토큰 무효화, `completeUpdate()` 실패 및 20초 timeout 콜백에 `!isFinishing()` 가드 추가 확인.
- **3개 앱 소스 바이트 패리티 검증 (패키지 선언 제외)**:
  - `AppInfoActivity.java` (`001615AD126D`), `AppUpdateInteraction.java` (`D7EF3BADBF06`), `AppUpdateState.java` (`36FE63BF0579`) — **3개 앱 100% 동일**.
- **P0 게이트 재확인**: PhotoPlace `MainActivity.java:7102` 순수 뷰 바인딩 1줄 유지 (추가 변경 0줄).
- **독립 JUnit XML 및 재빌드 APK 대조**:
  - `PhotoPlace`: **133 suites / 730 tests / 0 failures·errors·skipped** | `14,171,226 bytes` | SHA-256 `585D257ED2AEAA348E95E174856B6D9EDEA84F06A9CAE88ADE3073986FED2A80`
  - `QuickBeauty`: **14 suites / 101 tests / 0 failures·errors·skipped** | `138,307,164 bytes` | SHA-256 `645B22CC6D7300F432DA49B7F63C2711009354693F82D72B9DD3B0A2356E7468`
  - `QuickCut(퀵비디오)`: **6 suites / 32 tests / 0 failures·errors·skipped** | `28,408,812 bytes` | SHA-256 `D253DC82619FD54D1F576F0A81E40819743521A1B9CF4AA1CE7B6F75AE2BAB5A`
- **남은 확인 (비차단)**: 실제 Play FLEXIBLE 다운로드/설치 흐름(동일 서명·출시 앱 ID·상위 `versionCode` Play 내부 테스트) 및 QuickBeauty 편집 후 `초기화` 버튼 노출 시 좁은 화면(폴드 커버/글자 확대) 실기기 확인. 제품 코드 동시 수정 없음.

---

## 1. P0 게이트 및 핵심 통과 항목

- **PhotoPlace `MainActivity.java` P0 게이트 — 통과**
  - [MainActivity.java](app/src/main/java/com/example/gallerysorter/MainActivity.java#L7102)에 `AppInfoEntry.attach(linearLayout, this);` **순수 뷰 바인딩 1줄**만 추가됨. 업데이트 판단·상태·Play 호출 로직 0줄.
- **QuickBeauty / QuickCut 진입 격리 — 통과**
  - `QuickBeauty` `MainActivity.kt:253` (`AppInfoEntry.bind(...)`), `QuickCut` `MainActivity.kt:167` (`topBar.addView(AppInfoEntry.button(this))`) 각 1줄 진입 바인딩만 추가. 기존 편집/저장/스토리/미디어 권한 흐름 및 QuickBeauty 개인정보 처리방침 안내·링크 보존 확인.
- **명시적 `completeUpdate()` 호출 — 통과**
  - `AppInfoActivity.performAction()`에서 `status == READY` 버튼 클릭 시에만 `manager.completeUpdate()` 호출. 앱 시작 시 자동 팝업·강제 재시작 없음.
- **출시 패키지 fallback 및 실패 오표시 차단 — 통과**
  - `AppUpdateBrand.STORE_PACKAGE` (`com.photoplace.app` / `com.quickbeauty.app` / `com.photolab.quickvideo`)를 직접 사용해 `.dev`/`.debug` 오염 없음.
  - `AppUpdateState.resolve`에서 `UpdateAvailability.UNKNOWN` 및 조회 실패는 `RETRY`로 분리해 `CURRENT`(최신 버전)로 오표시하지 않음.
- **UI 렌더링 (`UI_GUIDE.md`) 및 독립 아티팩트 대조 — 통과**
  - 에뮬레이터 캡처 3종(`C:/work/outputs/app-update-2026-12-08/PhotoPlace-app-info.png`, `QuickBeauty-app-info.png`, `QuickCut-app-info.png`) 직접 확인: 각 앱 브랜드 팔레트·카드·인셋·상태바 대비 모두 자연스러움.
  - UI hierarchy(`cut-home.xml`, `now.xml`, `pp-ko-settings.xml`)에서 `⋯` 버튼 `126×126px`(48×48dp) 및 인접 버튼 겹침 없음 확인.
  - 3개 앱 JUnit XML 및 APK SHA-256 독립 대조 결과 Codex 보고와 100% 일치:
    - `PhotoPlace`: 132 suites / 725 tests / 0 failures / 0 errors / 0 skipped (`C971CA93...65553D1`)
    - `QuickBeauty`: 13 suites / 96 tests / 0 failures / 0 errors / 0 skipped (`42978A1F...495165A3`)
    - `QuickCut`: 5 suites / 27 tests / 0 failures / 0 errors / 0 skipped (`9CFCB504...50681870`)

---

## 2. 보완 요청 사항 (세 앱 공통 `AppInfoActivity.java` / `AppUpdateState.java`)

### [P1 / Pre-release] Play 업데이트 동의 취소 직후 `onResume()`이 취소 문구(`update_cancelled`)를 즉시 덮어쓰고 재조회함
- **위치**: 3개 앱 공통 `AppInfoActivity.java:37-43`, `:62`, `:71-75`
- **원인**:
  - 사용자가 `업데이트하기`를 눌러 `manager.startUpdateFlowForResult(...)`로 Play 동의 시트가 열리면 `AppInfoActivity`는 `onPause()`로 전환된다.
  - 사용자가 취소(`RESULT_CANCELED`)하면 Android 생명주기상 `updateLauncher` 콜백(`render(AppUpdateState.Status.RETRY, getString(R.string.update_cancelled))`)이 실행된 **직후 `onResume()`이 호출**된다.
  - `onResume()`이 무조건 `refresh()`를 호출하고, `refresh()`는 `querying == false && status != INSTALLING` 조건을 통과해 즉시 `render(Status.CHECKING, null)`로 취소 안내를 지우고 `getAppUpdateInfo()`를 재실행한다.
  - 결과적으로 사용자가 `update_cancelled`("업데이트를 취소했어요…") 문구를 보지 못하고 화면이 `확인 중… → 업데이트하기`로 되돌아간다.
- **수정 제안**:
  - `private boolean skipNextResumeRefresh;` 플래그를 추가해 `updateLauncher`의 비-`RESULT_OK` 분기에서 `skipNextResumeRefresh = true`로 설정하고, `onResume()`에서 `if (skipNextResumeRefresh) { skipNextResumeRefresh = false; return; }`으로 한 차례 건너뛴다.
  - 사용자가 명시적으로 `업데이트 확인` 버튼을 누르면 정상 재조회된다. (`RESULT_OK`일 때는 `onResume()`의 `refresh()`로 다운로드 상태를 동기화.)

### [P1 / Pre-release] `InstallStatus.INSTALLED`가 `AppUpdateState.resolve`에서 `RETRY`(확인 실패)로 오분류됨 + `PENDING` 시 `0%` 표기
- **위치**: 3개 앱 공통 `AppUpdateState.java:8-18`, `AppInfoActivity.java:44-51`
- **원인**:
  - `AppInfoActivity.listener`는 상태 수신 시 `AppUpdateState.resolve(true, 0, state.installStatus(), false)`를 호출한다.
  - `AppUpdateState.resolve`에 `InstallStatus.INSTALLED` 분기가 없어, Play가 설치 완료 상태(`InstallStatus.INSTALLED`)를 전달하면 마지막 `return Status.RETRY;`로 떨어져 **"업데이트를 확인하지 못했어요"**가 표시된다.
  - 또한 `InstallStatus.PENDING`(또는 `totalBytesToDownload() <= 0`)일 때도 `AppInfoActivity.java:48-49`가 무조건 `update_progress`를 포맷해 `update_background` 문구 대신 `"다운로드 중 · 0%"`로 고정 표시된다.
- **수정 제안**:
  - `AppUpdateState.resolve`에 `if (install == InstallStatus.INSTALLED) return Status.CURRENT;` 분기를 추가하고, `AppUpdateStateTest`에 `InstallStatus.INSTALLED` 회귀 테스트를 추가한다.
  - `AppInfoActivity.listener`에서 `state.installStatus() == InstallStatus.DOWNLOADING && state.totalBytesToDownload() > 0`일 때만 `update_progress`를 포맷하고, `PENDING` 또는 총 크기 미확정 시 `null`을 넘겨 `update_background` 안내를 사용한다.

### [P2 / Follow-up] `DOWNLOADING` 중 앱 복귀 시 `CHECKING` 깜빡임 및 `completeUpdate()` 가드 보완
- **위치**: 3개 앱 공통 `AppInfoActivity.java:73-75`, `:95-97`, `:76-80`
- **내용**:
  - `DOWNLOADING` 상태에서 사용자가 다른 앱을 갔다 `AppInfoActivity`로 복귀하면 `onResume() → refresh()`가 `render(Status.CHECKING, null)`을 먼저 그려 진행 중 상태가 잠깐 `확인 중…`으로 깜빡인다. `status == DOWNLOADING`일 때는 UI를 `CHECKING`으로 덮지 않고 조용히 `getAppUpdateInfo()`만 조회해 `DOWNLOADED`/`DOWNLOADING`/실패 결과를 반영하는 편이 자연스럽다.
  - `completeUpdate().addOnFailureListener`의 `!isDestroyed()`에 `&& !isFinishing()` 조건을 맞추고, 20초 timeout 콜백도 `isFinishing()`을 함께 확인하면 일관적이다.

### [P2 / Follow-up] `QuickBeauty` 좁은 화면(폴드 커버 + 글자 확대 + 편집 후 `초기화` 표시) 실물 확인
- 현재 `now.xml`(1080×2400)에서는 `btnReset`이 숨김 상태라 겹침이 없다. 편집 후 `btnReset`(초기화)이 노출된 상태의 좁은 화면/글자 확대에서 `txtTitle` · `⋯` · `초기화` · `스토리` · `저장` 간섭 여부를 실기기에서 1회 확인 권장.

---

## 3. 다음 단계
- Codex가 위 **P1 2건**(취소 직후 `onResume` 덮어쓰기 방지, `InstallStatus.INSTALLED` 처리 및 `PENDING`/`total<=0` 진행률 문구)과 단위 테스트를 세 앱에 보완해 `REVIEW_REQUEST_App_Update_2026-12-08.md` / `WORKLOG_2026-12-08.md`를 갱신하면, Antigravity가 자동 감지해 즉시 최종 재검증 후 Confirm 판정을 갱신한다.
