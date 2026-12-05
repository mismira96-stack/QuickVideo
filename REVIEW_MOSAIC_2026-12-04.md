# QuickCut (퀵컷) — `1.0.6` 구간 모자이크(Mosaic) 기능 크로스 AI 리뷰

> **문서 상태**: Antigravity 1차 코드·검증 리뷰 완료 (Ready for Codex Follow-up)
> **작성일자**: 2026-12-04
> **검토 대상**:
> - 워크로그: [WORKLOG_2026-12-03.md](file:///c:/work/projects/퀵비디오/WORKLOG_2026-12-03.md)
> - 신규 모듈: [MosaicModels.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicModels.kt), [MosaicEffect.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEffect.kt), [MosaicPreviewState.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicPreviewState.kt), [MosaicEditor.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt), [MosaicOverlayView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicOverlayView.kt), [MosaicRangeView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicRangeView.kt)
> - 기존 수정 파일: [EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt), [VideoExporter.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoExporter.kt), [VideoModels.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoModels.kt), [VlloTimelineView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VlloTimelineView.kt)
> - 테스트/로그: [MosaicOperationsTest.kt](file:///c:/work/projects/퀵비디오/app/src/test/java/com/quickvideo/app/MosaicOperationsTest.kt), [MosaicReviewInstrumentation.kt](file:///c:/work/projects/퀵비디오/app/src/androidTest/java/com/quickvideo/app/MosaicReviewInstrumentation.kt), `C:\work\releases\QuickVideo\mosaic-device-test.log`, `mosaic-preview-test.log`

---

## 1. 4대 관점 체크리스트 총평

| 검토 영역 | 판정 | 핵심 코멘트 |
| :--- | :---: | :--- |
| **① 아키텍처 & 톤앤매너** | **PASS** | • 모자이크를 **원본 시간(`startMs`~`endMs`) + 원본 정규화 좌표(`0..1`)**로 `VideoClip.mosaics`에 불변 저장해 분할·트림·배속·확대·이동·회전·반전·Undo와 완벽히 호환되는 설계가 매우 훌륭합니다.<br>• 기존 하단 10개 버튼 배치를 건드리지 않고 우상단 `모자이크` 버튼 + 접이식 패널로 분리해 기존 UX를 해치지 않았습니다. |
| **② GPU 셰이더 & MP4 추출 정합성** | **PASS (미세 보완 1건)** | • `MosaicEffect`를 `SpeedChangeEffect`·`Presentation`·`MatrixTransformation` 앞에 배치해 확대·이동·회전·반전 시에도 모자이크가 대상에 1:1로 고정됩니다.<br>• Media3 1.4.1 `GlProgram` 16-float 버퍼 제한을 `GLES20.glUniform4fv(..., 8, ...)`로 우회해 `exportIntervals` 및 `editedExport`(트림+분할+2배속) GPU 테스트를 이미 통과한 점이 돋보입니다. |
| **③ 프리뷰 파이프라인 (`ExoPlayer`)** | **ISSUE (수정 필요)** | • 현재 `mosaic-preview-test.log`에서 `player=2/0/400/null` (`STATE_BUFFERING`), `frames=[]`로 프리뷰가 멈추는 이슈가 진행 중입니다. 동적 `setVideoEffects()` 전환 및 `MosaicPreviewState.frame()` 캐싱 방식 개선이 필요합니다 (아래 **2절 ③번**). |
| **④ 인터랙션 & 엣지 케이스** | **ISSUE (수정 필요 3건)** | • 모자이크 패널이 열린 상태에서 다른 클립을 탭/스크럽할 때의 **대상 클립 불일치** 및 **구간 칩 미갱신**, 긴 영상에서 **좁은 모자이크 막대 우측/본문 드래그 불가** 버그를 발견했습니다 (아래 **2절 ①·②·④번**). |

---

## 2. 반드시 수정이 필요한 버그 4건 (Priority Findings)

### ① [CRITICAL] 화면에 표시된 클립과 드래그 저장 대상 클립 불일치 ([MosaicEditor.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt#L72-L74), [L174-L178](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt#L174-L178))
- **원인**:
  - `MosaicEditor.refresh()`(174~178행)는 **현재 재생선(`host.mosaicTimeMs`) 위치의 클립(`placement`)** 모자이크를 `overlay`에 그려줍니다.
  - 반면 `overlay.onChange`(72~74행)는 **`host.mosaicSelectedClip`**에 `commit()`합니다.
- **재현 시나리오**:
  1. 클립이 2개(클립 0, 클립 1)이고 재생선이 클립 1에 있으며 모자이크 패널이 열려 있는 상태.
  2. 사용자가 타임라인에서 클립 0을 단순 탭 (`VlloTimelineView` 정책상 `seek = false`이므로 `selectedClipIndex`는 `0`으로 바뀌지만 `playheadMs`는 클립 1에 유지됨).
  3. 프리뷰 화면에는 여전히 **클립 1의 영상과 클립 1의 모자이크 박스**가 보이는데, 사용자가 그 박스를 드래그하면 **`host.mosaicSelectedClip`(클립 0)의 `mosaics` 리스트에 클립 1의 모자이크가 저장**되거나 `sourceDurationMs` 범위 초과로 예외가 발생합니다.
- **수정 제안**:
  - `MosaicOverlayView`가 현재 화면에 표시 중인 `clipIndex`를 함께 보유하여 `onChange(clipIndex, region, finished)`로 전달하거나, `overlay.onGestureStart` 시 `host.mosaicEnter()`(선택 클립으로 재생선 동기화) 또는 `findPlacementAt(host.mosaicClips, host.mosaicTimeMs)?.index`를 기준으로 commit하도록 통일해 주세요.

### ② [HIGH] 타임라인 클립 전환 시 모자이크 패널 구간 칩(`chips`) 미갱신 ([MosaicEditor.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt#L153-L173), [EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt#L525-L531))
- **원인**:
  - 사용자가 타임라인을 스크럽해 다른 클립으로 넘어가거나 다른 클립을 탭하면 `EditorActivity.onClipSelected()` → `updateClipInfoUi()` 및 `updateTimeLabel()`이 모두 **`mosaicEditor.refresh(rebuildChips = false)`**만 호출합니다.
  - 그 결과 `title`과 `selected`는 새 클립 기준으로 바뀌지만 **패널의 칩 바(`chips`)는 이전 클립의 모자이크 목록이 그대로 남아 있는 상태**가 됩니다.
- **수정 제안**:
  - `MosaicEditor` 내부에 `private var lastChipsClipIndex = -1`을 두고, `refresh(rebuildChips)`에서 `if (rebuildChips || lastChipsClipIndex != host.mosaicSelectedClip)`일 때 칩을 다시 그리도록 보강하면 스크럽 성능은 유지하면서 불일치를 완전히 없앨 수 있습니다.

### ③ [HIGH] `MosaicPreviewState` 동적 `setVideoEffects()` 전환 및 `FALLBACK` 전체 모자이크 플래시 방지 ([MosaicPreviewState.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicPreviewState.kt#L53-L68), [EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt#L153))
- **관찰된 현상**:
  - `C:\work\releases\QuickVideo\mosaic-preview-test.log`에서 `Preview at 200 expected=1400/1 actual=-1/-1 ... frames=[] ... player=2/0/400/null` (`STATE_BUFFERING`) 실패가 확인되었습니다.
- **원인 분석 및 개선안**:
  1. **동적 `setVideoEffects()` 전환 제거**: `setupPlayer()`에서 `setVideoEffects(emptyList())`로 시작했다가 첫 모자이크 추가 시 `setVideoEffects(listOf(mosaicEffect))`로 교체하면, Media3 1.4.1 `CompositingVideoSinkProvider.setVideoEffects()`가 일시정지 상태에서 `maybeRegisterInputStream()`을 재호출하면서 파이프라인 상태 꼬임이 생길 수 있습니다. 처음부터 **`setVideoEffects(listOf(mosaicEffect))`를 고정 부착**하고 `mosaicPreview.enabled == false`일 때는 `regions()`가 `emptyList()`(`uCount = 0` 패스스루)를 반환하게 하면 런타임 재구성이 필요 없습니다.
  2. **`frame()` 사전 기록 + stale 정리**: `MosaicPreviewState.frame()`에 `if (!enabled) return`이 있으면 첫 모자이크를 추가하기 직전에 디코딩되어 있던 프레임의 `timeUs`가 `frames` 맵에 없어서, `enabled = true` 전환 직후 `frames[timeUs] == null` → **`FALLBACK`(화면 전체 모자이크)**이 번쩍일 수 있습니다. `frame()`은 512-entry LRU이므로 항상 기록하고, `update()` 시 현재 `scene`에 없는 옛 `uid` 엔트리만 정리하는 편이 안전합니다.
  3. **참고 (`player=2` 버퍼링 멈춤 확인)**: `MediaCodecVideoRenderer.java` 860~864행에 따르면 `videoSink != null`일 때 `TextureView`의 surface size(`MSG_SET_VIDEO_OUTPUT_RESOLUTION`)가 전달되기 전이거나 `rebuildPlayerPlaylist`가 `mosaicCommit` 직후 중복 호출될 때 디코더 출력이 지연될 수 있으므로, 위 1번(고정 이펙트) 적용 후 `MosaicReviewInstrumentation`에서 `EditorActivity`의 `TextureView` 준비 여부도 함께 확인해 주세요.

### ④ [MEDIUM] 긴 영상에서 좁은 모자이크 막대의 우측 끝점/본문 드래그 불가 ([MosaicRangeView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicRangeView.kt#L49-L52))
- **원인**:
  ```kotlin
  mode = if (abs(event.x - startX) < 16f * d) -1
      else if (abs(event.x - endX) < 16f * d) 1 else 0
  ```
  - 1분 이상 긴 영상(`pxPerSecond = 16dp/s`)에서 1~2초짜리 모자이크 막대는 폭이 `16dp~32dp`밖에 안 됩니다.
  - 이때 `startX` 판정(`16dp`)이 먼저 실행되므로, **막대의 오른쪽 끝이나 가운데를 눌러도 항상 왼쪽 끝(`mode = -1`)이 잡혀 오른쪽 끝점 조절이나 막대 전체 이동이 불가능**해집니다.
- **수정 제안**:
  - 핸들 판정 반경을 `val edgeGrab = minOf(16f * d, (endX - startX) / 3f)`로 비례 축소하고, 막대가 아주 좁을 때(`endX - startX < 18f * d`)는 중앙을 누르면 이동(`0`), 좌/우 중 더 가까운 쪽은 끝점(`-1`/`1`)으로 분기해 주세요.
  - 추가로 [MosaicEditor.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt#L93)에서 오른쪽 끝점을 드래그 완료(`finished`)했을 때는 시작점(`s`) 대신 끝점 직전(`(e - 1).coerceAtLeast(s)`)으로 seek하면 사용자가 방금 맞춘 끝 장면을 바로 확인할 수 있어 UX가 훨씬 자연스럽습니다.

---

## 3. 소소한 보완 및 실기기 검증 포인트 (Polish & Edge Cases)

1. **[VideoExporter.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoExporter.kt#L130) 두 번째 클립 첫 프레임 음수 오프셋 방어**:
   - 이전 클립에 `SpeedChangeEffect`(예: `1.5x` 등 비정수 배속)가 있을 때 `itemStartUs` 계산과 실제 디코더 첫 프레임 `timeUs` 사이에 1ms 반올림 오차가 생기면 `timeUs - itemStartUs < 0`이 되어 `trimStartMs == 0`인 클립의 0번 프레임에서 모자이크가 1프레임 풀릴 수 있습니다.
   - `clip.trimStartMs + (timeUs - itemStartUs).coerceAtLeast(0L) / 1000L`로 음수를 막아두면 안전합니다.
2. **[MosaicEditor.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicEditor.kt#L144) 오류 메시지 보존**:
   - `setBoundary()`에서 `catch (e: IllegalArgumentException)` 시 `e.message`를 무시하고 항상 `"시작점은 끝점보다 앞이어야 해요."`를 표시하고 있어, 동시 8개 제한에 걸렸을 때도 잘못된 메시지가 나옵니다. `show(e.message ?: "시작점은 끝점보다 앞이어야 해요.")`로 바꿔 주세요.
3. **[MosaicRangeView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/MosaicRangeView.kt#L29-L38) 재생선(Playhead) 세로줄 연속 표시**:
   - `VlloTimelineView` 바로 아래에 붙는 `MosaicRangeView`에도 현재 `playheadMs` 위치의 파란 세로줄을 이어 그려주면, 재생선 위치와 모자이크 막대의 시작·끝이 한눈에 정렬되어 보입니다.
4. **실기기 카메라 세로 영상(`METADATA_KEY_VIDEO_ROTATION = 90/270`) 검증**:
   - 합성 테스트 영상(`540×960`, `rotation = 0`)과 달리 실제 폰 카메라로 찍은 세로 영상은 `1920×1080 + rotation 90°`입니다. Media3 `CompositingVideoSinkProvider`는 `rotationEffect`를 `MosaicEffect` 앞에 붙이므로 좌표계가 맞을 것으로 보이나, `Transformer` 추출 경로에서도 동일한지 실기기 카메라 영상으로 1회 검증해 주세요.

---

## 4. 상호 참조
- 당일 워크로그: [WORKLOG_2026-12-03.md](file:///c:/work/projects/퀵비디오/WORKLOG_2026-12-03.md)

---

## 5. Antigravity 2차 최종 리뷰 (Codex 보완 반영 후 확인 — 2026-12-04 00:32)

> **최종 판정**: **PASS — 실기기 확인(QA) 준비 완료** (Google Drive APK `SHA-256: DD429E4F...` 검증 완료)

### ① 1차 리뷰 반영 확인 (전 항목 완료)
- **표시 클립 vs 저장 클립 불일치**: `MosaicEditor.kt`에서 `gestureClipId`를 현재 재생선 표시 클립 ID로 고정해 커밋하도록 정확히 수정됨 (`PASS`).
- **클립 전환 시 칩 미갱신**: `lastChipsClipId != current?.id` 비교를 추가해 클립 전환 즉시 칩이 재구성되도록 수정됨 (`PASS`).
- **고정 `mosaicEffect` 부착 + 512프레임 사전 캐시 + stale UID 정리**: `MosaicPreviewState.kt` 및 `EditorActivity.kt`에 깔끔하게 반영되었으며, 일시정지 중 1ms 왕복 seek 프리뷰 갱신(`pausedEdit=PASS`)과 패널 확장 시 `TextureView` Surface 재연결 보정(비모자이크 외곽 RGB 오차 `19.81 → 2.09/255`)까지 추가 개선된 점이 매우 인상적입니다 (`PASS`).
- **좁은 막대(20dp) 핸들 분리 + 재생선 연결 + 끝점 조절 후 seek + 음수 오프셋 방어 + 오류 메시지 보존**: 모두 코드 및 계측 테스트(`narrowRanges=PASS`, `exportIntervals=PASS`, `editedExport=PASS`, `100%/130%` 모두 `PASS`)로 검증 완료 (`PASS`).

### ② 정식 출시(`1.0.6`) 전 실기기 확인 및 소소한 코드 메모 (2건)
1. **실기기 카메라 세로 영상(`rotation = 90/270`) + 빠른 탐색 확인 (최우선 실기기 체크)**:
   - 실제 폰 카메라로 촬영한 세로 영상에서 모자이크 박스 위치와 추출 MP4 모자이크 위치가 일치하는지, 그리고 에뮬레이터에서 간헐적으로 관찰된 `STATE_BUFFERING` 정지가 실기기 하드웨어 디코더에서 재현되지 않는지 확인하면 정식 배포 준비 완료입니다.
2. **소소한 코드 순서 메모 (`MosaicEditor.kt` L170 vs L173)**:
   - `MosaicEditor.refresh()`에서 `ranges.invalidate()`(170행)가 `ranges.selectedId = selected`(173행)보다 3줄 먼저 호출되고 있습니다. Android UI 스레드 특성상 실제 드로우 시점에는 최신 값이 그려지지만, 추후 유지보수 시 `ranges.selectedId = selected` 이후에 `ranges.invalidate()`를 호출하도록 순서를 맞춰 두면 더 깔끔합니다.
