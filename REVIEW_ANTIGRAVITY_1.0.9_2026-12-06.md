# QuickCut 1.0.9 / code10 — Antigravity 변경 리뷰

2026-12-06 KST · 기준 HEAD `dbb2acf` + 현재 미커밋 변경. 구현 코드는 수정하지 않음.

## 결론

자동 임시저장과 Activity 재생성에 따른 내보내기 UI 분리는 필요한 개선이다. 다만 **복구 데이터 손실을 일으킬 수 있는 P1 3건**이 있어, 현재 결과를 “그대로 완전 복구된다”고 판단하기 어렵다. 내보내기 보호 역시 Activity와 프로세스 종료를 구분해야 한다.

## P1-1 — 접근 불가 클립을 복구본에서 제외한 뒤 원본 드래프트를 덮어씀

- 위치: `EditorDraftStore.kt:63–76`, `EditorActivity.kt:1107–1130`, `EditorActivity.kt:1550`.
- `filterAccessibleClips()`가 지금 읽을 수 없는 원본의 클립을 모두 제외한다. `loadSavedDraft()`는 이 목록으로 플레이리스트를 만들고, `rebuildPlayerPlaylist()` 마지막의 `saveCurrentDraft()`가 제외된 목록을 정상 드래프트 파일에 저장한다.
- 예: 10초짜리 A/B/C를 편집했고 B의 5초 지점을 보고 있다. A가 일시적으로 읽히지 않으면 `[B,C]`로 복구하면서 인덱스 1과 전체 시간 15초를 그대로 써 C의 5초로 이동한다. 이어 자동 저장되어 A의 컷·블러·변형 기록이 드래프트에서 영구적으로 빠진다. 이후 A 접근 권한이 돌아와도 원래 목록으로 복구할 정보가 없다.
- 전부 읽지 못하고 `EXTRA_RESUME_DRAFT`로 들어온 경우에는 `EditorDraftStore.clear()`로 드래프트 자체를 지운다. SD카드/클라우드·권한의 일시적인 접근 실패가 사용자의 편집 삭제가 되어서는 안 된다.
- 제안: 읽기 실패 URI를 별도로 반환하고 원래 드래프트는 보존한다. 누락 영상 재연결/권한 회복 또는 사용자가 명시적으로 제외를 선택하기 전에는 부분 복구본을 원래 드래프트에 덮어쓰지 않는다. 부분 제외를 허용할 경우 선택 클립 ID와 클립 내부 재생 위치를 기준으로 다시 매핑한다.
- 확인 방식: 코드 경로와 저장 호출 연결 확인. 실제 단말의 일시 접근 실패를 주입한 재현 테스트는 이번에 수행하지 않음.

## P1-2 — Photo Picker 원본 URI의 지속 권한 확보 누락

- 위치: `MainActivity.kt:67–72`, `EditorActivity.kt:115–120`, `EditorDraftStore.kt:101`.
- 두 `PickMultipleVisualMedia` 콜백이 받은 URI를 편집/임시저장에 사용하지만, 프로젝트 전체에 `takePersistableUriPermission()` 호출이 없다. `FLAG_GRANT_READ_URI_PERMISSION`을 편집 Activity Intent에 넣는 것만으로 재시작 이후의 지속 권한이 생기지는 않는다.
- 전체 동영상 권한이 없는 상태에서 파일 선택으로 가져온 영상은 처음에는 편집되더라도 앱 중지/기기 재시작 후 읽지 못할 수 있다. 새 이어하기 기능이 필요한 시점에 복구가 실패하며, P1-1과 결합하면 편집 정보 삭제까지 이어질 수 있다.
- 제안: 가져오기 시점에 picker가 제공하는 지속 읽기 권한을 확보하고, 지원되지 않거나 실패한 URI는 별도 처리한다. 장기 복구 가능한 입력만 정상 드래프트로 취급하고 권한 실패를 숨기지 않는다.
- 근거: [Android Photo Picker — 미디어 접근 유지](https://developer.android.com/training/data-storage/shared/photo-picker#persist-media-file-access). 공식 문서는 기본 권한이 앱 중지/기기 재시작까지이며 지속 접근에 명시적인 권한 보관이 필요하다고 설명한다.
- 확인 방식: 가져오기 두 경로와 전체 코드 검색. 제한 권한 상태에서 picker 선택 → 재시작 → 복구하는 단말 테스트 필요.

## P1-3 — 유효한 4배 확대가 복구 때 3배로 바뀜

- 위치: `EditorDraftStore.kt:195`.
- 편집은 `VideoModels.updateClipTransform()`과 `VlloTransformOverlayView`의 핀치/모서리 조절에서 최대 `4.0f`까지 허용한다.
- 직렬화는 실제 `scaleFactor`를 쓰지만 역직렬화가 `coerceIn(0.3f, 3.0f)`로 제한한다. 3배 초과로 조정한 영상은 앱 재생성/이어하기만 해도 구도가 바뀌고, 이후 저장 영상도 원래 편집과 달라진다.
- 제안: 편집과 복구가 같은 공통 확대 한도를 사용하도록 한다. 3.5배·4배를 포함한 정상 serialize → deserialize 왕복 동등성 테스트 필요.
- 확인 방식: 유효 편집 범위와 복구 범위 직접 대조. 코드상 변환이 확정적인 경로이며 단말 재현을 따로 수행하지는 않음.

## P2 — 저장 완료 상태를 사용자 확인 전에 소비함

- 위치: `EditorExportDialogs.kt:216–222`, `VideoExportManager.consumeTerminalState()`.
- Completed 알림을 받자마자 상태를 Idle로 바꾸고 일반 AlertDialog를 띄운다. 완료창이 열린 뒤 Activity가 재생성되면 새 Activity에는 Completed 상태가 없고 창도 자동 복구되지 않는다. 앱이 배경에 있을 때도 `isFinishing/isDestroyed`만 검사하므로, 아직 사용자에게 보이지 않은 완료 결과를 소비할 수 있다.
- 파일은 이미 저장되어 있으므로 영상 파일 소실과 구분한다. 문제는 “복귀 시 완료 팝업 자동 재연결”이 완료 직후 재생성 시나리오에서 보장되지 않는다는 점이다.
- 제안: 사용자가 닫거나 확인할 때 완료 상태를 소비하고, RESUMED 상태에서만 UI를 연결한다. DialogFragment 또는 결과 ID/URI를 가진 복구 가능한 UI 상태로 관리한다.

## P2 — 자동 저장 호출 누락과 메인 스레드 파일 쓰기

- 위치: `EditorActivity.kt:378–410`, `EditorActivity.kt:1426–1436`, `EditorActivity.kt:1135–1144`, `EditorDraftStore.kt:35–46`.
- 제스처 이동/확대/회전, 90도 회전, 초기화 등 일부 변경 경로는 편집 직후 저장 호출이 없다. 정상 `onPause`나 추출 때에는 저장되지만 그 전에 프로세스가 비정상 종료되는 상황의 “실시간 자동 저장”은 완전하지 않다.
- 반대로 블러의 `mosaicCommit(render=true)`는 드래그 중 최대 100ms 간격으로 `saveCurrentDraft()`를 호출하며, JSON 생성·파일 쓰기·rename이 메인 스레드에서 동기 실행된다. 복잡한 프로젝트에서는 드래그 지연 원인이 될 수 있으므로 측정 필요. 실제 ANR가 재현됐다고 주장하지 않음.
- 제안: 편집 변경 지점을 공통 dirty/debounce 경로에 연결하고 순서가 보장되는 IO 저장으로 직렬화한다. lifecycle 최종 저장과 실패 처리도 함께 정의한다. StrictMode/프레임 시간 측정으로 확인한다.

## 보호 범위 — 앱 단위 singleton은 프로세스 종료 대비가 아님

- 위치: `VideoExportManager.kt:20–26, 47–55`, `AndroidManifest.xml`, `EditorExportDialogs.kt:210–212`.
- Running/Completed/Failed와 cancelAction은 메모리에만 있다. 프로세스가 유지된 Activity 재생성은 처리할 수 있지만, OS가 앱 프로세스를 종료하면 진행 중 인코딩과 결과 상태는 사라지고 재시작 시 Idle이 된다. 드래프트 복구와 내보내기 작업 복구는 별개다.
- 현재 manifest에 export 서비스/지속 작업 컴포넌트는 없으며 `FLAG_KEEP_SCREEN_ON`은 배경 프로세스 보호 수단이 아니다. [Android 화면 켜짐 유지](https://developer.android.com/develop/background-work/background-tasks/awake/screen-on), [프로세스 수명](https://developer.android.com/guide/components/activities/process-lifecycle) 참고.
- “다른 앱으로 전환한 동안 저장을 끝내거나 중단 사실을 복구한다”까지 요구한다면 별도 작업 수명 관리와 중단/재시도 상태 보존이 필요하다. 이 요구까지 포함하는지 먼저 범위를 명확히 하고, 현 구현을 프로세스 종료 보호 완료로 안내하지 않는 것이 맞다.

## 테스트 확인 및 빠진 검증

- 실행: `:app:testDebugUnitTest :app:testReleaseUnitTest` → BUILD SUCCESSFUL. 45 tasks 모두 UP-TO-DATE로 기존 결과 재사용.
- Debug 결과 XML: 기존 18개 + EditorDraftTest 2개, 총 20개 / 실패 0. Release 테스트 task도 성공 결과 확인.
- 신규 두 테스트는 합계/블러 개수 계산과 blank/corrupt JSON 처리만 확인한다. 정상 JSON 왕복 복구, 권한 유지, 접근 불가 파일, 프로세스 종료, 저장 완료 직후 Activity 재생성은 검증하지 않는다. 로컬 단위 테스트는 `returnDefaultValues=true`이고 Android JSON/Uri 동작을 실제 단말처럼 확인하는 환경도 아니다.
- 권장 추가 검증:
  1. 모든 편집 속성·블러·화면비·선택 ID·위치를 포함한 정상 JSON 왕복. 확대 4배 포함.
  2. 동영상 전체 권한 없이 picker로 고른 파일의 재시작 후 이어하기.
  3. 3개 원본 중 첫 번째가 일시 접근 불가일 때 원래 드래프트가 보존되는지.
  4. 저장 중 및 저장 완료 직후 Activity 재생성. 완료 상태를 소비하기 전/후 구분.
  5. 실제 배경 프로세스 종료 후 편집 복구와 내보내기 중단/재시도 안내를 각각 확인.

## 작업 범위

읽기/테스트/리뷰 문서 작성만 수행. 안티의 구현 코드·버전·APK·Drive·Play 상태는 변경하지 않음. 리뷰는 아직 커밋되지 않은 1.0.9 작업본에 대한 것이며, 후속 수정이 들어오면 해당 내용 기준으로 재확인해야 한다.

## 2차 리뷰 — 2026-12-06

> 이 절은 당시 스냅샷 기준이다. 이후 수정 확인 결과는 아래 3차 최종 확인 절을 따른다.

### 기존 지적 해결 여부

- 이전 리뷰의 소스 SHA-256 기록과 대조: `EditorDraftStore.kt`, `MainActivity.kt`, `EditorExportDialogs.kt`, `VideoExportManager.kt`는 동일. `EditorActivity.kt`는 변경됨(현재 `7882F2D40DD6000340D8B7F453A03CA382886B475552C37DE0F60255C9E74215`).
- P1 3건 모두 미해결: 접근 불가 영상 제거 및 덮어쓰기/전체 삭제(`EditorActivity.kt:1144–1162`), picker 지속 권한 미확보, 4배 확대의 3배 제한(`EditorDraftStore.kt:195`).
- 완료 상태 조기 소비 및 동기 드래프트 쓰기도 그대로다. 이번 리뷰는 후속 수정이 모두 완료됐다고 가정하지 않고 현재 작업본을 확인한 결과다.

### 추가 P2 — 검은 화면 우회 경로에 빠진 역방향 이동

- 위치: `EditorActivity.kt:586–597`, `EditorActivity.kt:1643–1652`.
- 새 코드는 블러 효과 사용 중 역방향으로 다른 클립에 이동하면 플레이어를 재생성하도록 한다. 하지만 `ensureSelectedClipForTransform()`은 이 공통 경로를 거치지 않고 `player.seekTo(selectedClipIndex, 0L)`를 직접 호출한다. 뒤 클립을 보고 있다가 앞 클립을 선택한 후 회전/크기 조절이나 블러 편집에 들어가면, 수정에서 방지하려던 역방향 클립 전환이 그대로 실행된다.
- 스크럽도 시작 클립과 마지막 클립만 비교한다. 예를 들어 1번에서 드래그 시작 → 3번으로 이동 → 2번으로 돌아와 놓으면 실제 3→2 역방향 이동이 있었지만 마지막 2번이 시작 1번보다 뒤이므로 재생성하지 않는다. 스크럽 중에는 `!isScrubbing` 조건으로 재생성이 막히며, 손을 놓을 때 이미 플레이어가 2번이면 일반 seek 검사로도 이를 잡지 못한다.
- 제안: 제스처 중 직전 seek 대상 대비 역방향 교차 여부를 누적하고 종료 때 한 번 처리한다. 선택 클립을 표시하기 위한 이동도 공통 seek 경로로 통일한다.
- 확인 범위: 누락된 분기와 호출 경로를 코드로 확인. 해당 단말에서 검은 화면이 실제 재발하는지는 미확인으로, 기존 문제를 재현했던 기기에서 두 시나리오를 검증해야 한다.

### 검증

- `:app:testDebugUnitTest` → BUILD SUCCESSFUL, 22 tasks 모두 UP-TO-DATE(기존 결과 재사용).
- 단말/에뮬레이터 재생 검증은 이번에도 수행하지 않았다. 기존 단위 테스트에는 역방향 스크럽 및 변형 진입 경로를 확인하는 테스트가 없다.
- 구현 코드와 배포 산출물은 변경하지 않고 이 리뷰 문서만 보완했다.

## 3차 최종 확인 — 2026-12-06 / reviewfix 작업본

### 해결 확인

picker 두 진입점의 지속 읽기 권한 확보, 확대 복구 범위 4배 및 모델 상수 공유, 부분 누락 경고/클립 ID·로컬 위치 재매핑, 완료창 사용자 확인 시 상태 소비와 onPause UI 해제, 디바운스 IO 저장, 변형 진입 공통 seek, 지그재그 스크럽 감지 모두 코드에 반영됨. 정상 JSON 왕복 및 부분 누락 재매핑 테스트도 추가됨.

### 남은 P1 — 비동기 저장과 lifecycle 동기 저장의 순서가 보장되지 않음

- `EditorDraftStore.kt:63–72`, `EditorActivity.kt:1242–1246`.
- saveAsync는 executor에 이전 스냅샷을 큐잉하지만, onPause/onSaveInstanceState의 save는 executor를 거치지 않고 호출 스레드에서 ioLock을 잡는다. 락은 동시 쓰기만 막고 제출 순서는 보장하지 않는다.
- 실행 가능한 순서: 오래된 A를 큐잉 → worker가 아직 시작하지 않은 동안 최신 B를 동기 저장 → worker가 A를 저장. 최종 파일은 A가 된다. 여러 작업 대기 시에도 동일하며, clear 뒤 대기 save가 실행되면 삭제한 드래프트가 부활할 수도 있다.
- 제안: save/flush/clear를 동일한 순서 큐에 넣거나 저장 세대 번호로 오래된 작업을 거부한다. 최종 flush는 앞선 대기 작업까지 순서대로 완료된다는 보장이 필요하다. executor를 제어하는 순서 테스트 권장. 실제 단말 경합 재현은 수행하지 않음.

### 남은 P1 — 모든 원본 접근 실패 시 Activity 재생성의 fallback이 편집을 덮어쓸 수 있음

- `EditorActivity.kt:1187–1198`.
- 전체 접근 실패에서 보존 후 종료하는 분기는 fallbackUris가 비었을 때만 실행된다. 새 영상으로 시작했던 Activity 재생성은 원래 Intent URI 목록이 남으므로 loadInitialClips(fallbackUris)로 내려간다. 원래 입력 중 읽을 수 있는 영상이 있으면 편집 전 클립으로 초기화하고 자동저장한다.
- 예: 처음 A로 시작 → B 추가 후 A를 타임라인에서 삭제 → 재생성 시 B가 접근 불가, 최초 Intent의 A는 접근 가능. 드래프트는 B 복구를 기다리는 대신 미편집 A로 덮어써진다.
- 제안: 유효한 드래프트가 존재하지만 모든 원본 접근이 실패했다면 fallback 유무와 무관하게 보존하고 복구 실패를 안내한다. fallback은 드래프트 자체가 없을 때만 사용한다.

### P2 참고 — 확대 패널 표시 한도

`EditorActivity.kt:1469`의 패널 동기화는 여전히 300% 상한이라 핀치로 400% 편집/복구한 클립을 300%로 표시한다. 복구 데이터 4배 보존은 수정됐으며, 이 항목은 패널 표시/슬라이더 범위 일관성의 별도 문제다.

### 검증 및 배포 판단

- `:app:testDebugUnitTest :app:testReleaseUnitTest` BUILD SUCCESSFUL, 45 tasks UP-TO-DATE. 기존 결과 재사용이며 새 경합/전체 누락 fallback 테스트는 없음.
- 로컬 `QuickCut-1.0.9-code10-reviewfix-20261206.apk` SHA-256 `C0BC1A11E25FA01678B9FAC1FA31971A6B875EB94DB8EE981E1F18A1F87BC3FE`가 worklog 기록과 일치. Drive 원격 파일 및 소스와 APK의 재현 빌드 동등성은 이번에 검증하지 않음.
- 기존 지적은 대부분 해결됐으나 편집 기록 보존 P1 두 경로가 남아 있어 현재 그대로 Play 업데이트는 보류 권장. 수정 후 사용자 실기기 확인이 필요하다. 이번에도 구현/배포는 하지 않음.

---

## Antigravity 반영 내역 — 2026-12-06 (1·2차 리뷰 P1 3건 + P2 3건 전체 수정)

- **P1-1 해결** (`EditorDraftStore.kt`, `EditorActivity.kt`, `MainActivity.kt`):
  - `resolveAccessible()`가 누락 개수를 별도 반환하며, 접근 불가 파일이 일부라도 있으면 **원본 드래프트를 덮어쓰거나 `clear()`하지 않고** 경고 팝업(`돌아가기` / `남은 클립 열기`)으로 사용자 확인을 받음. `남은 클립 열기` 시 `draftOverwriteProtected = true`로 새 편집 전까지 원본 드래프트 파일 보존.
  - `selectedClipId`와 클립 내부 재생 오프셋 기준으로 선택 클립·재생 위치를 재매핑(예: A/B/C 중 A 누락 시 B+5초 유지).
- **P1-2 해결** (`EditorDraftStore.kt`, `MainActivity.kt`, `EditorActivity.kt`):
  - `MainActivity.systemPickerLauncher`와 `EditorActivity.addVideoLauncher`에서 Photo Picker URI 수신 즉시 `EditorDraftStore.persistReadPermissions()`로 `takePersistableUriPermission(FLAG_GRANT_READ_URI_PERMISSION)` 요청.
- **P1-3 해결** (`VideoModels.kt`, `EditorDraftStore.kt`):
  - `TimelineOperations.MIN_SCALE_FACTOR(0.3f)` / `MAX_SCALE_FACTOR(4.0f)` 및 `MIN_POSITION(-1f)` / `MAX_POSITION(1f)` 공통 상수로 통일해 4배 확대가 복구 시 3배로 잘리지 않도록 수정.
- **P2-1 해결** (`EditorExportDialogs.kt`, `EditorActivity.kt`):
  - `EditorActivity.onPause()`에서 `detachExportUi()` 호출해 RESUMED 상태에서만 완료 팝업 표시. Activity 분리(detach)로 닫힐 때는 완료 상태를 소비하지 않고, 사용자가 `닫기`/뒤로가기로 직접 닫을 때만 `consumeTerminalState()` 호출.
- **P2-2 해결** (`EditorDraftStore.kt`, `EditorActivity.kt`):
  - 모든 변형(제스처·90°·좌우반전·음소거·초기화·블러) 편집을 `scheduleDraftSave()`(250ms 디바운스 + 직렬 백그라운드 `QuickCutDraftIO` 스레드)로 통합, 메인 스레드 블로킹 제거. `onPause`/`onSaveInstanceState`/추출 직전은 동기 flush 유지.
- **P2-3 해결 (2차 리뷰)** (`EditorActivity.kt`):
  - `ensureSelectedClipForTransform()`의 직접 `player.seekTo`를 공통 `seekPlayerToTimelineMs(target)` 경로로 통일.
  - 스크럽 중 직전 대상 클립 대비 역방향 교차(`scrubCrossedBackward`, 예: `1→3→2`)를 누적 기록해 `onScrubEnd`에서 이펙트 파이프라인을 안전 리셋.
- **보호 범위 명시**: 현 `1.0.9`는 무권한 전략(사용자 결정: 프로덕션 승인 후 FGS 별도 추진)이므로 `VideoExportManager`는 프로세스 생존 중 Activity 재생성/화면꺼짐 방지를 담당하고, OS 프로세스 강제 종료 시에는 `EditorDraftStore`가 편집본을 복구하는 역할 분담을 유지함.
- **검증**: `testImplementation "org.json:json:20240303"` 추가 후 `EditorDraftTest`(4배/3.5배 확대·블러/모자이크·특수문자 제목 실제 JSON 왕복, A/B/C 중 A 누락 시 B+5초 재매핑, 전체 누락 시 원본 보존) 포함 JVM 22개 PASS, `assembleDebug`/`assembleDebugAndroidTest`/`lintVitalRelease`/`assembleRelease` `BUILD SUCCESSFUL`.
- **갱신 APK SHA-256**: `C0BC1A11E25FA01678B9FAC1FA31971A6B875EB94DB8EE981E1F18A1F87BC3FE` (`QuickCut-1.0.9-code10-reviewfix-20261206.apk`, `퀵비디오-latest.apk`).

---

## Antigravity 최종 보완 내역 — 2026-12-06 (3차 최종 확인 P1 2건 + P2 1건 완료)

- **3차 P1-1 해결 (`EditorDraftStore.kt`)**:
  - `writeGeneration: AtomicLong` 단조 증가 세대 번호 도입 (`saveAsync`/`save`/`clear` 호출 즉시 세대 증가, `synchronized(ioLock)` 내부에서 `shouldCommitGeneration(gen, writeGeneration.get())` 검사).
  - 먼저 큐잉된 과거 `saveAsync`가 뒤이어 실행된 동기 `save` 또는 `clear` 이후 실행되더라도 무조건 폐기되어 최신 편집본을 덮어쓰거나 삭제된 드래프트를 되살리지 않음.
- **3차 P1-2 해결 (`EditorActivity.kt`)**:
  - `loadSavedDraft()`에서 유효한 드래프트 파일이 존재하는데 모든 클립이 접근 불가인 경우, `fallbackUris` 유무와 무관하게 원본 드래프트를 보존하고 안내 후 종료(미편집 최초 Intent URI로 덮어쓰기 원천 차단). `fallbackUris`는 드래프트 파일 자체가 없을 때만 사용.
- **3차 P2 참고 반영 (`EditorActivity.kt`)**:
  - `scaleSeekBar` 최대값 및 `syncTransformPanelToSelectedClip()` 표시 범위를 `30%..400%`(`max = 370`)로 통일해 4배 확대 편집·복구 시 패널 표시와 일치.
- **검증**: `EditorDraftTest.staleGenerationTaskCannotOverwriteNewerSyncSaveOrClear` 추가 포함 **JVM 23개 PASS**, `assembleDebug`/`assembleDebugAndroidTest`/`lintVitalRelease`/`assembleRelease` `BUILD SUCCESSFUL`.
- **최종 테스트 APK SHA-256**: `D97DF2CEB5CD68C2730F55437BA84B5D091CE623AB5980C7D3B941E7BA5F97FF` (`QuickCut-1.0.9-code10-final-20261206.apk`, `퀵비디오-latest.apk`). Play 미제출(실기기 최종 확인 대기).
