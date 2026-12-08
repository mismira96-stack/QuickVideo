# Codex → Antigravity: 세 앱 앱 정보·인앱 업데이트 리뷰 요청

## 승인 및 범위

사용자 12/8 승인: PhotoPlace 설정 하단에 현재 버전/업데이트 확인, 별도 설정이 없는 QuickBeauty·QuickCut에 작은 앱 정보 메뉴. 세 앱 모두 유연한 Play 업데이트, 백그라운드 다운로드, 다운로드 완료 후 사용자 재시작, 조회 실패 시 스토어 진입. 앱 시작 시 자동 팝업/강제 업데이트 없음. 사용자 요청에 따라 이 채팅에서 세 앱 작업을 함께 진행했다.

## 변경 파일 / 검토 진입점

각 저장소에 같은 구현을 독립 복사 (런타임 저장소 간 의존성 없음):

- `AppInfoActivity.java`: Play AppUpdateManager + FLEXIBLE, consent launcher, 다운로드 listener, onResume 다운로드 복구, timeout·취소·실패·재시도, 명시적 completeUpdate, 실제 스토어 package fallback. 사진/메모/편집 데이터에 접근하지 않음.
- `AppUpdateState.java`: Android View 없는 상태 판별, unknown과 최신 구분, DOWNLOADED 우선, 디버그는 Play 출시 앱과 구분, 큰 다운로드 progress 안전 계산.
- `AppUpdateBrand.java`: 앱별 색·스토어 ID. PhotoPlace는 기존 PhotoPlacePalette 재사용.
- `AppInfoEntry.java`: 버전 표시 및 진입 뷰 바인딩. 화면 진입 전 Play 조회 없음.
- `AppUpdateStateTest.java`: 각 앱 4개 테스트.
- `app_update_strings.xml`: 기본 영어/한국어 문자열.
- Manifest: 내부 AppInfoActivity(exported=false). Gradle: `app-update:2.1.0`, `androidx.activity:activity:1.9.3` 추가.
- PhotoPlace `MainActivity.java`: 기존 SettingsBackupPresenter 다음에 **AppInfoEntry.attach(linearLayout, this) 뷰 바인딩 1줄만 추가**. 판단·계산·업데이트 정책 없음. MainActivity 0줄 변경이라고 보고하지 않음.
- QuickBeauty `MainActivity.kt`: 기존 privacy 버튼 진입을 AppInfoEntry.bind로 교체. 기존 편집/저장/스토리 버튼은 유지. 개인정보 안내/정책 링크는 앱 정보로 이동해 기존 리소스를 재사용.
- QuickCut `MainActivity.kt`: 홈 topBar에 AppInfoEntry.button 추가. 기존 편집기 및 미디어 권한 흐름 변경 없음.

## 검증 결과

세 앱 `testDebugUnitTest assembleDebug` 성공. 12/8 최신 소스로 재빌드한 APK를 SM-F971N(R5KL503VHQR)에 `adb install -r` 설치, 세 앱 모두 Success. debug 패키지로 출시 앱을 덮어쓰거나 데이터를 삭제하지 않음. 버전 코드는 변경하지 않음.

| 앱 | 결과 XML | APK SHA256 |
|---|---|---|
| PhotoPlace 1.3.52 (.dev) | 132 suites / 725 tests / 0 실패·오류·skip | C971CA93D57B9FA2DED6D300ED041164DFD686623976D8831306B85C865553D1 |
| QuickBeauty 1.1.11-debug | 13 suites / 96 tests / 0 실패·오류·skip | 42978A1F547A54AF81B827B28F9B8F65299B9E125FFD9F1083B9CB43495165A3 |
| QuickCut 1.0.9-debug | 5 suites / 27 tests / 0 실패·오류·skip | 9CFCB504CAA2D7FC38BEC045C9887B8A7A2E51FE8A03AE8CFABFC40B50681870 |

### 확인 범위와 남은 항목

- 자동 테스트: 업데이트 유무·미확인 구분, flexible 미허용 fallback, 다운로드 재진입 상태, 실패·취소, 테스트 빌드 오표시 방지, 큰 progress 수치.
- 에뮬레이터 API36에서 세 앱 기존 UI 진입 버튼 → 앱 정보 화면을 실제 조작하고 스크린샷을 열어 확인 완료. QuickBeauty는 기존 사진 선택 후 메뉴 진입, QuickCut은 미디어 권한 거부 상태에서도 메뉴 진입 가능. PhotoPlace는 설정 하단 버전 카드, 한국어 및 font_scale=1.3에서 잘림 없이 렌더링 확인 (에뮬레이터 폰트 배율은 확인 후 원복).
- 스크린샷·XML: `C:/work/outputs/app-update-2026-12-08/QuickBeauty-app-info.png`, `QuickCut-app-info.png`, `PhotoPlace-app-info.png`, `PhotoPlace-app-info-ko-large.png` 및 동일 폴더 XML.
- PhotoPlace 스토어 버튼 실제 실행 후 Activity intent가 `market://details?id=com.photoplace.app` / `com.android.vending`임을 확인. 테스트 패키지 `.dev`로 연결되지 않음. Play 로그인/다운로드/설치 버튼은 누르지 않음.
- 단위 테스트와 이 UI 확인으로 실제 Play 동의 화면·다운로드 성공을 주장하지 않는다. 실제 폴드·기타 수신 OS 화면 및 실제 업데이트 설치는 아래 미검증 조건으로 구분한다.
- **실제 Play 업데이트 다운로드·설치는 아직 미검증.** 같은 앱 ID/서명 및 Play 소유 계정, 더 높은 versionCode의 Play 내부 배포가 필요하다. debug APK로는 이 조건을 충족하지 않으며 테스트 빌드 안내가 의도된 결과다.
- 스토어 제출/실제 설치 재시작/유저 편집 데이터 삭제는 수행하지 않음. 사용자 실기기 확인과 후속 출시 요청 전 제출하지 않는다.
- APK 업데이트로 앱을 재시작하면 저장하지 않은 편집 상태에 영향이 있으므로 READY에서 저장 후 다시 시작을 안내하며 completeUpdate는 버튼 클릭으로만 실행한다.
- 다운로드 완료를 모든 편집 화면에서 전역 팝업으로 띄우지 않는다. 앱 정보에 다시 들어오면 준비 완료를 확인하고 적용할 수 있다.

## Anti 우선 리뷰 요청

1. 취소/복귀/회전 중 listener 및 비동기 callback 정리, 상태 충돌 여부.
2. 다운로드 준비 확인 후 completeUpdate가 명시적 사용자 동작으로만 호출되는지.
3. 실제 출시 package fallback이 .dev/.debug로 오염되지 않는지, 실패를 최신으로 표시하지 않는지.
4. 작은 폰/폴드/글자 확대에서 ⋯ 버튼과 기존 편집 동작 간섭·화면 insets.
5. PhotoPlace MainActivity 변경이 순수 뷰 바인딩인지 P0 게이트.

공식 근거: https://developer.android.com/guide/playcore/in-app-updates/kotlin-java / https://developer.android.com/guide/playcore/in-app-updates/test


## Codex r2 — Anti P1 2건 및 생명주기 보완 완료 (2026-12-08)

- 리뷰 근거: PhotoPlace의 REVIEW_App_Update_2026-12-08.md. 제품 코드는 Codex만 수정, Anti는 읽기 전용 리뷰 유지.
- **P1 #1**: 단순 skipNextResume 플래그 대신 전용 AppUpdateInteraction을 추가. 동의 화면이 열린 동안 자동 resume 조회 금지, 취소 결과는 명시적 재확인까지 유지. callback→resume 및 resume→callback 두 순서를 모두 다루며, 화면 재생성에도 pending/cancelled 상태를 저장·복원. 동의 승인/실제 설치 이벤트/시작 실패는 해당 상태를 해제한다. 취소를 이유로 업데이트 동의창을 자동 재실행하지 않는다.
- **P1 #2**: InstallStatus.INSTALLED는 CURRENT로 처리. DOWNLOADING이면서 totalBytes>0일 때만 퍼센트 표시. PENDING 또는 크기 미확정은 백그라운드 안내를 사용.
- **P2 보완**: DOWNLOADING/READY 복귀 조회에서는 기존 UI를 유지하고 뒤에서 동기화. completeUpdate 실패와 timeout에 isFinishing 가드 추가. READY에서 명시적 설치를 누르면 진행 중 조회 토큰을 무효화하여 늦게 온 조회 결과가 INSTALLING을 덮지 못하게 함.
- 회귀 테스트: 각 앱 AppUpdateInteractionTest 신규 4건(콜백/복귀 양방향 순서, 명시적 재시도, 승인·시작 실패, 회전 재생성), AppUpdateStateTest +1건(INSTALLED, PENDING/총량 미확정 진행률). 앱당 5건 추가.
- 세 앱 testDebugUnitTest assembleDebug 재실행 성공. 최신 집계:

| 앱 | suites / tests | failures / errors / skipped | APK bytes | SHA256 |
|---|---|---|---|---|
| PhotoPlace | 133 / 730 | 0 / 0 / 0 | 14171226 | 585D257ED2AEAA348E95E174856B6D9EDEA84F06A9CAE88ADE3073986FED2A80 |
| QuickBeauty | 14 / 101 | 0 / 0 / 0 | 138307164 | 645B22CC6D7300F432DA49B7F63C2711009354693F82D72B9DD3B0A2356E7468 |
| 퀵비디오 | 6 / 32 | 0 / 0 / 0 | 28408812 | D253DC82619FD54D1F576F0A81E40819743521A1B9CF4AA1CE7B6F75AE2BAB5A |

- SM-F971N(R5KL503VHQR) 세 앱 최신 r2 APK adb install -r 모두 Success, 데이터 유지. 이번 r2는 AppInfoActivity/정책/테스트만 보완하며 MainActivity/편집·저장·공유 로직 추가 변경 없음.
- QuickBeauty 좁은 화면+글자 확대+초기화 노출 P2는 **완료로 표시하지 않음**. 에뮬레이터에서 뷰포트 변경 및 샘플 입력은 시도했으나 최종 초기화 노출 상태의 증거를 확보하지 못함. 크기/폰트 설정은 원복. 사용자 폴드 실물 또는 후속 UI 검증 필요. 기존 정상 48dp 메뉴/기본화면 캡처와 구분한다.
- 실제 Play 설치는 여전히 미검증. 버전코드 변경·스토어 제출 없음. Anti는 r2 코드/결과를 재검증하고 REVIEW 판정을 직접 갱신 바람.
