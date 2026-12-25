# QuickCut 1.0.12 / code 13 — Codex 교차 리뷰 요청

- **작성일**: 2026-12-25 KST (Antigravity)
- **기준 커밋**: `daf41f3` (`1.0.11 / code 12`, Play Store 프로덕션 출시 완료본) + 현재 워킹트리 미커밋 변경 (`1.0.12 / code 13`)
- **배포 상태**: 미커밋 · Play Store 미제출 (실기기 `SM_F971N`에 `1.0.12-debug` 설치 및 Drive 동기화 상태)
- **테스트 APK**: `G:\내 드라이브\퀵비디오-latest.apk` / `G:\내 드라이브\Codex APK\QuickCut-1.0.12-code13-music-cut-jumpbar-20261225.apk`
  - `SHA-256`: `9FB1535972955F22321F46E351788C66851BA938579090152CA630A036469050`

---

## 1. 변경 요약

### (A) 타임라인 왼쪽·오른쪽 트림 핸들 드래그 수정
- **배경**: 실사용 피드백 — 오른쪽 핸들 드래그는 잘리는데 왼쪽 핸들 드래그는 동작하지 않는 것처럼 보임.
- **원인**: `TRIM_LEFT` 중 `playheadMs = updated.timelineStartMs`(`0ms`)와 `viewportCenterMs = null`이 유지되어 왼쪽 흰 핸들이 `centerX`에 얼어붙어 보였고, 필름스트립 썸네일이 `trimStartMs`를 반영하지 않았으며, 드래그 중 프리뷰 시크·`↶ 취소` 스냅샷·엣지 뒤로가기 제스처 차단이 빠져 있었음.
- **수정**:
  - `VlloTimelineView.kt`: `computeLeftTrimViewportCenterMs()`로 오른쪽 끝을 화면에 고정해 왼쪽 핸들이 손가락을 1:1 트래킹하도록 수정(`TRIM_RIGHT`도 왼쪽 끝 고정). 필름스트립 `trimStartMs` 오프셋 적용, 터치 반경 `24dp → 28dp` 확대 및 더 가까운 핸들 우선 선택, Android Q+ 좌우 40dp `systemGestureExclusionRects` 적용.
  - `EditorActivity.kt`: 드래그 트림 시작 시 실제 변화가 처음 발생한 시점에 `pushUndoSnapshot()` 1회 호출, 80ms 쓰로틀 프리뷰 `player.seekTo()`, 종료 시 `rebuildPlayerPlaylistInternal()` 및 역방향 이펙트 리셋 연동.

### (B) 온디바이스 YAMNet `음악 구간` 감지 + VLLO 스타일 하단 인라인 패널
- **배경**: 개인 레슨/발레 클래스 영상에서 음악 구간(마킹·본수업)을 자동 감지해 분할·정리하는 기능. 회사 테스트 APK(`QuickCut Release Test`)에서 검증된 YAMNet(`assets/yamnet.tflite`, Apache 2.0) + TFLite 로직을 이식하되, 기본 회색 시스템 `AlertDialog` 팝업을 제거하고 편집기 다크/블루 톤에 맞는 비차단 인라인 UI로 재설계.
- **구현**:
  - **엔진 (`app/src/main/java/com/quickvideo/app/musicdetector/`)**:
    - `MusicModels.kt`: `AudioKind`, `AudioSegment`, `AnalysisProgress`, `AudioAnalysis`, `DetectorOptions(0.36f, 0.20f, 1200L, 1500L, 0.0025f)`, `FrameScores`
    - `PcmWindows.kt`: 16kHz 모노 박스필터 리샘플러, `7680` 샘플(`480ms`) hop, `±80ms` 타임스탬프 갭 패딩/스킵
    - `Segmentation.kt`: 2연속 onset(`>= 0.36`), 유지(`>= 0.20`), `<= 1500ms` 갭 브리지, `>= 1200ms` 최소 길이, 구간 길이 가중 평균 confidence
    - `Yamnet.kt`: `assets/yamnet.tflite` `FileChannel.map` + `Interpreter(2 threads)` + 무음 RMS 단축 경로 + AudioSet 클래스 집계(`MUSIC=132`, `133..276 * 0.85f`, `SPEECH=0..12`, `SILENCE=494`, `24..32` 노이즈 제외)
    - `MusicSegmentDetector.kt`: `MediaExtractor` + `MediaCodec` (`PCM_16BIT` / `PCM_FLOAT`), 15초 스톨 타임아웃, `Thread.isInterrupted()` 취소, 4프레임마다 진행률 콜백
  - **타임라인 연산 (`MusicCuts.kt`, `VideoModels.kt`)**:
    - `TimelineOperations.splitAtSource(clips, clipIndex, splitSourceMs)`
    - `MusicCuts.visibleMusicSegments()`, `boundaries()`, `split()`, `keepOnlySegments()`
  - **인라인 UI (`MusicCutPanelController.kt`, `VlloTimelineView.kt`, `EditorToolIconView.kt`, `EditorActivity.kt`)**:
    - 하단 툴바 6번째 버튼 **`음악 구간`** (`IconType.MUSIC_CUT`) 추가 (`speedPanel`, `transformPanel`, `mosaicEditor`와 상호 배타)
    - 분석 중 모달 없이 하단 인라인 진행바 + `취소` 표시, URI 기준 분석 결과 캐시
    - 완료 시 가로 스크롤 칩(`✓` 체크 토글 + `♪N MM:SS–MM:SS` 탭 시 즉시 점프, 같은 칩 재탭 시 재생/일시정지) + 타임라인 클립 위 민트(`#34D399`) 하이라이트 바·경계선 표시
    - 원탭 액션 2종 (`↶ 취소` 지원): **`경계 분할 (N곳)`**, **`음악만 남기기 (M개)`**

### (C) 분할 클립 1줄 점프 바 (`#1`, `♪ #2`, ...)
- **배경**: 분할 후 클립이 많아지면 타임라인을 손으로 드래그해 이동하기 번거롭다는 실기기 피드백 반영.
- **구현 (`EditorActivity.kt`, `MusicCutPanelController.kt`)**:
  - `clips.size > 1`일 때만 `transportBar`와 `timelineView` 사이에 1줄 가로 스크롤 점프 바 표시 (`clips.size <= 1`이면 `View.GONE`).
  - 캐시된 YAMNet 분석 결과가 있는 클립 중 음악 비중이 50% 이상인 클립에는 민트색 `♪` 배지 표시(`isClipMusic()`).
  - 칩 1탭 → 해당 클립 시작점으로 즉시 선택·점프, 선택된 칩 재탭 → 재생/일시정지. `⏮`/`⏭` 버튼(`jumpToClipEdge`)도 `updatePlayPauseIcon()` 및 `updateClipInfoUi()` 동기화 보강.

---

## 2. 변경 및 신규 파일 목록

### 수정 파일
- `app/build.gradle`: `versionCode 13`, `versionName "1.0.12"`, `androidResources { noCompress += "tflite" }`, `org.tensorflow:tensorflow-lite:2.16.1`
- `app/src/main/java/com/quickvideo/app/VlloTimelineView.kt`: 좌/우 트림 1:1 트래킹·필름스트립 오프셋·제스처 제외 + 음악 구간 하이라이트 오버레이
- `app/src/main/java/com/quickvideo/app/EditorActivity.kt`: 드래그 트림 실시간 프리뷰·Undo, `음악 구간` 버튼·패널 연동, 분할 클립 1줄 점프 바
- `app/src/main/java/com/quickvideo/app/EditorToolIconView.kt`: `IconType.MUSIC_CUT` 아이콘 추가
- `app/src/main/java/com/quickvideo/app/VideoModels.kt`: `TimelineOperations.splitAtSource()` 추가
- `app/src/test/java/com/quickvideo/app/TimelineOperationsTest.kt`: 왼쪽 트림 1:1 뷰포트·클램핑 테스트 추가
- `WORKLOG.md`: `1.0.12` 작업 기록

### 신규 파일
- `app/src/main/assets/yamnet.tflite` (4,126,810 bytes)
- `app/src/main/assets/YAMNet-LICENSE.txt` (Apache 2.0)
- `app/src/main/java/com/quickvideo/app/musicdetector/MusicModels.kt`
- `app/src/main/java/com/quickvideo/app/musicdetector/PcmWindows.kt`
- `app/src/main/java/com/quickvideo/app/musicdetector/Segmentation.kt`
- `app/src/main/java/com/quickvideo/app/musicdetector/Yamnet.kt`
- `app/src/main/java/com/quickvideo/app/musicdetector/MusicSegmentDetector.kt`
- `app/src/main/java/com/quickvideo/app/MusicCuts.kt`
- `app/src/main/java/com/quickvideo/app/MusicCutPanelController.kt`
- `app/src/test/java/com/quickvideo/app/MusicCutsAndSegmentationTest.kt`

---

## 3. Codex 중점 리뷰 요청 항목

1. **Media3 1.4.1 블러(VideoEffects) + 역방향 클립 이동 정합성**:
   - `jumpToClipIndex()`, `MusicCutPanelController.onJumpToTimelineMs()`, `onClipTrimChanged()` 경로에서 블러 효과가 켜져 있을 때 앞쪽 클립으로 점프/트림할 경우 검은 화면 우회 경로가 없는지 확인.
2. **YAMNet / MediaCodec 디코딩 안정성 & 리소스·취소 처리**:
   - `MusicSegmentDetector.kt`, `Yamnet.kt`, `PcmWindows.kt`에서 예외·중간 취소(`runInterruptible` + `Thread.isInterrupted()`)·오디오 없는 영상·특이 샘플레이트/채널·긴 영상(20분+) 처리 시 누수, 스톨, OOM, 또는 잘못된 경계 계산 가능성 점검.
3. **패널/클립 상태 동기화 및 Undo/드래프트 정합성**:
   - 분석 도중 클립 선택 변경·분할·삭제·트림·`onPause`/Activity 재생성 시 `MusicCutPanelController` 상태 꼬임 여부.
   - `MusicCuts.split()` / `MusicCuts.keepOnlySegments()` 실행 시 기존 클립의 `mosaics`(블러 구간), `speed`, 변형, Undo 복원 및 `EditorDraftStore` 자동저장과의 정합성.
   - `onClipTrimChanged()`에서 `isTrimGestureActive` + Undo 스냅샷 + 배속(`speed != 1f`) + 다중 클립 왼쪽 트림 시 경계/시크 계산 오류 여부.
4. **UI 레이아웃 및 작은 화면/큰 글씨(130%) 대응**:
   - 하단 6개 버튼 툴바(`삭제`, `회전/크기`, `좌우반전`, `음소거`, `배속`, `음악 구간`), `clipJumpScroll`, `musicCutPanel`, `timelineView`가 동시에 열렸을 때 미리보기 영역 압박·잘림·터치 타겟 문제 여부.
5. **감도/과분할 UX 및 릴리즈 체크**:
   - 현재 기본값(`minMusicMs=1200ms`, `bridgeGapMs=1500ms`)에서 개인 레슨 영상이 잘게 쪼개진다는 사용자 피드백이 있음 → 프레임 점수 캐시 기반 감도 토글(`[정밀 | 보통 | 긴 곡]`) 추가 필요성/설계 의견 포함.
   - Play Store AAB 패키징 관점에서 `tensorflow-lite` ABI/라이선스/용량 이슈 여부.

---

## 4. 현재 검증 결과

- 실행 커맨드:
  - `.\gradlew.bat :app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:lintVitalRelease :app:assembleRelease --console=plain` → **BUILD SUCCESSFUL**
  - 점프 바 추가 후 `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintVitalRelease --console=plain` → **BUILD SUCCESSFUL**
- 실기기(`SM_F971N` / `R5KL503VHQR`)에 `1.0.12-debug` 설치 완료.
- 미수행 검증: 큰 글씨(130%) 스크린샷 캡처, 블러+음악구간 복합 E2E, `bundleRelease` AAB 크기 실측.

---

## Codex 리뷰 — 1차

> (Codex가 아래에 P0/P1/P2 및 개선 의견을 자유롭게 추가해 주세요.)

- 전체 결과: [REVIEW_ANTIGRAVITY_1.0.12.md](REVIEW_ANTIGRAVITY_1.0.12.md).
- P1: 분석 대상 삭제 후 현재 다른 원본에 분석 결과를 바인딩·적용할 수 있음. ID/URI/요청 세대 검증 필요.
- P1: 실제 release APK의 arm64-v8a/x86_64 `libtensorflowlite_jni.so` LOAD 정렬이 모두 4096. 16KB 호환 런타임 및 최종 AAB/APK 검증 필요.
- P2: 트림 복원 드래그에서 플레이어가 기존 잘린 범위에 갇혀 확장 구간을 미리 볼 수 없음.
- 테스트 작업 성공, Release XML 38 tests / failures 0. 130% GUI·실제 블러/분석 복합 E2E·16KB 기기 추론·최종 AAB 검증은 이번 리뷰에서도 미수행.
- 감도 UX 제안: 현재 `AudioAnalysis`는 최종 구간만 보관하므로 토글만 추가해서는 원시 점수 기반 재분할이 불가능하다. 프레임 점수 캐시와 분류/세그멘테이션 분리 후, 최소 길이·갭 연결을 조절하는 소수 프리셋을 검토한다. 실제 레슨 샘플에서 짧은 곡 누락과 과분할을 함께 평가하고, 별도 범위 합의 후 구현한다.

## Codex 리뷰 — 2차 추가

> 아래는 2차 당시 결과다. 이후 안티 수정 완료를 확인한 최신 판단은 맨 아래 3차 완료 확인을 따른다.

- [상세 리뷰의 2차 추가 리뷰](REVIEW_ANTIGRAVITY_1.0.12.md) 참조. 최초 분석 귀속/16KB/트림 복원 지적은 코드·ELF 검사상 보완 확인(16KB LOAD=16384).
- 남은 P1: 자동 재생으로 다음 클립에 진입하는 경로에서 음악 패널이 이전 클립에 남아, 선택된 영상과 실제 컷 적용 대상이 다를 수 있음.
- 추가 P2: trim으로 앞 음악 구간이 없어지면 배열 인덱스로 보관한 체크 상태가 뒤 구간으로 옮겨감.
- P3: 현재 clip trim의 구간 개수와 원본 전체 음악/대화 길이가 한 제목에 혼용됨.
- 테스트 작업 성공/Release 39 tests 실패 0(기존 결과 재사용). 단말·130% GUI·최종 AAB·16KB 실제 추론은 미검증. 구현 및 배포는 하지 않음.

## Codex 리뷰 — 3차 완료 확인

- 수정 중 소스와 빌드/기록을 모니터링한 뒤 이전 P1/P2/P3 보완을 확인했다. [상세 리뷰의 3차 완료 확인](REVIEW_ANTIGRAVITY_1.0.12.md) 참조.
- 자동 재생 선택 변경→패널 갱신 + 현재 선택 ID/URI의 적용 직전 검증, 원본 불변 구간 키 기반 체크 상태, trim/배속을 반영한 요약 길이 모두 반영.
- Debug/Release XML 각각 40 tests / 실패·오류 0, 테스트 작업 및 lintVitalRelease 성공. 테스트 본체는 수정 후 기존 결과 재사용.
- Drive `퀵비디오-latest.apk`와 `Codex APK/QuickCut-1.0.12-code13-final-20261225.apk`가 로컬 debug APK와 SHA-256 `5B626326C051FF1265E5F626227C5D0A7678E4A70369AC0F39055B6C10241A44`로 동일함을 확인.
- 이 스냅샷에서 새 확정적 차단 결함은 발견하지 못했다. 사용자 실기기·복합 영상 출력·130% GUI·최종 AAB/16KB 추론 검증은 별도다. 이번에는 문서만 갱신했고 배포하지 않음.

---

## Antigravity 2차 수정 반영 — 2026-12-25 23:03 KST

1. **[P1 해결] 분석 귀속/삭제·전환 경합 방지**:
   - `MusicCutTargetResolver` (`MusicCuts.kt`) + `requestGeneration` (`MusicCutPanelController.kt`) 추가.
   - 분석 중 다른 원본 선택 시 기존 분석 취소, 완료 시 `resolveCompletionTarget`으로 현재 선택 클립의 URI 일치 여부만 바인딩(원본 삭제·다른 영상 전환 시 캐시만 저장하고 교차 바인딩 금지), `경계 분할`/`음악만 남기기` 실행 직전 `resolveActionTarget` 재검증, 지연 progress 갱신 세대 ID 필터링.
   - 회귀 단위 테스트 `targetResolverNeverBindsDeletedVideoAnalysisToAnotherVideo` 추가 (`MusicCutsAndSegmentationTest.kt`).
2. **[P1 해결] 16KB ELF 정렬 호환 런타임 교체 및 실측**:
   - `app/build.gradle`: `org.tensorflow:tensorflow-lite:2.16.1` → `com.google.ai.edge.litert:litert:1.4.2`.
   - `app-release-unsigned.apk` ELF64 PT_LOAD 실측:
     - `lib/arm64-v8a/libtensorflowlite_jni.so LOAD_align=16384,16384,16384`
     - `lib/x86_64/libtensorflowlite_jni.so LOAD_align=16384,16384,16384`
3. **[P2 해결] 트림 복원 중 실시간 미리보기**:
   - `EditorActivity.kt`: 이미 잘린 클립의 핸들을 바깥쪽으로 복원 드래그(`newTrimStartMs < trimBaseSourceStartMs || newTrimEndMs > trimBaseSourceEndMs`)할 때 임시 unclipped `MediaItem`으로 전환해 전체 소스 범위(`0..sourceDurationMs`) 프레임을 실시간 시크 표시, 드래그 종료/취소 시 전체 플레이리스트·블러·배속 복원.
4. **[사용자 피드백] 미리보기 화면 공간 확보**:
   - `음악 구간`/`배속`/`회전·크기` 패널이 열릴 때 `cutTrimBar` 자동 숨김 + `음악 구간` 패널 중 `clipJumpScroll` 숨김 + 헤더 1줄화·점프 바 슬림화(`~120dp` 확보).
   - 감도 토글은 사용자 합의에 따라 이번 범위에서 제외(후속 검토).
5. **재검증**:
   - `:app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:lintVitalRelease :app:assembleRelease` **BUILD SUCCESSFUL** (JVM 39 tests / failures 0).
   - 실기기 `SM_F971N`에 `1.0.12-debug` 설치 및 Drive 동기화 (`SHA-256: DA0AB29F1DE98FA3EBFCEA04D11A93A1690762FB9B8926093A0F6DA03EFFEC5C`).

## Codex 리뷰 — 2차 최종 확인

> (Codex가 위 2차 반영본 확인 후 결과를 남겨 주세요.)

---

## Antigravity 3차 수정 반영 (Codex 2차 지적 P1/P2/P3 해결) — 2026-12-25 23:15 KST

1. **[P1 해결] 자동 재생 클립 전환 동기화 및 선택 클립 일치 검증**:
   - `EditorActivity.kt` (`onMediaItemTransition`): `playWhenReady` 전환 시 `musicCutPanel.onTimelineStateChanged()` 명시 호출.
   - `MusicCutTargetResolver.resolveActionTarget(clips, selectedIndex, boundClipId, boundUri)`: 목록 검색이 아닌 **현재 `selectedIndex`의 클립 ID와 URI 일치**를 필수 조건으로 강화 (`MusicCuts.kt`, `MusicCutPanelController.kt`).
2. **[P2 해결] 안정 원본 구간 키 기반 체크/포커스 상태 보존**:
   - `VisibleMusicSpan(sourceStartMs, sourceEndMs, segment)` 도입 (`MusicCuts.kt`).
   - `MusicCutPanelController.kt`의 체크(`selectedSpanKeys`) 및 포커스(`focusedSpanKey`)를 배열 인덱스가 아닌 불변 원본 키(`sourceStartMs to sourceEndMs`)로 관리해, 트림으로 앞 구간이 제거되거나 Undo로 복원되어도 다른 구간의 체크 상태가 밀리지 않도록 수정.
3. **[P3 해결] 선택 클립 트림·배속 기준 음악/대화 시간 요약**:
   - `MusicCuts.clipDurationByKindMs(clip, analysis)` 추가 (`MusicCuts.kt`) 및 `MusicCutPanelController.bindAnalysis()` 연동으로 헤더 시간 요약과 표시 구간 개수의 기준을 현재 클립(트림+배속)으로 통일.
4. **회귀 테스트 및 재검증**:
   - `MusicCutsAndSegmentationTest.kt`: 자동 전환 후 미선택 클립 액션 거부, 트림 후 원본 키 기반 체크 상태 유지, 클립 트림·2배속 기준 요약 시간 계산 테스트 추가.
   - `:app:testDebugUnitTest :app:testReleaseUnitTest :app:assembleDebug :app:lintVitalRelease :app:assembleRelease` **BUILD SUCCESSFUL** (JVM 40 tests / failures 0).
   - Google Drive 테스트 APK 동기화 완료 (`QuickCut-1.0.12-code13-final-20261225.apk`, `SHA-256: 5B626326C051FF1265E5F626227C5D0A7678E4A70369AC0F39055B6C10241A44`).

## Codex 리뷰 — 3차 최종 확인

> (Codex가 위 3차 반영본 최종 확인 후 결과를 남겨 주세요.)
