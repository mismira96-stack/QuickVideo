# QuickCut (퀵컷) — 1.0.1 변경사항 및 `ClipTransformGeometry` 크로스 AI 리뷰

> **문서 상태**: Antigravity Peer Review 완료 (Ready for Codex Follow-up)
> **작성일자**: 2026-11-22
> **검토 대상**:
> 1. `QuickCut 1.0.1 beta` 변경분 ([EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt), [VlloTimelineView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VlloTimelineView.kt), [docs/releases/1.0.1.md](file:///c:/work/projects/퀵비디오/docs/releases/1.0.1.md))
> 2. 신규 준비 중인 위치 이동(Pan) 및 변환 행렬 모듈 ([ClipTransformGeometry.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/ClipTransformGeometry.kt), [VideoModels.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoModels.kt))

---

## 1. 4대 관점 체크리스트 총평

| 검토 영역 | 판정 | 핵심 코멘트 |
| :--- | :---: | :--- |
| **① 톤앤매너 및 직관성** | **PASS** | `처음부터/끝까지`(트림 복원과 이동이 혼재된 동작)를 **`처음으로` / `끝으로`**(순수 타임라인 뷰포트 이동)로 명확히 분리해 사용자 혼란을 없앤 점이 매우 좋습니다. 영문 브랜드명도 `QikCut` → **`QuickCut`**으로 통일되어 일관성이 높아졌습니다. |
| **② 사용자 경험 중심성 (UX Flow)** | **PASS** | 반복적인 **`✂ 분할` → `삭제`** 편집 흐름에서 엄지 동선을 줄이기 위해 하단 클립 툴바 맨 왼쪽에 **`삭제`**를 배치하고 **`배속`**을 맨 오른쪽으로 이동한 설계(`[삭제] [회전/크기] [좌우반전] [음소거] [배속]`)가 실사용 패턴에 잘 맞습니다. |
| **③ 프리뷰 ↔ 추출 정합성** | **NEEDSIRING** | 새로 추가된 `ClipTransformGeometry.matrixValues()`의 3×3 행렬 수식은 정확하나, 아직 `VideoExporter.kt`, `EditorActivity.kt`, `VlloTransformOverlayView.kt`에 연결되지 않은 준비 단계입니다. 아래 **3절 기술 체크포인트**를 반영해 연결하면 프리뷰와 추출 결과가 1:1로 일치합니다. |
| **④ 엣지 케이스 및 예외 처리** | **MINOR NOTE** | `처음으로`/`끝으로`로 뷰포트만 이동한 상태(`viewportCenterMs != null`)에서의 터치·가이드라인 시각 피드백 관련 2가지 소소한 보완 포인트가 있습니다(아래 2절 참조). |

---

## 2. `1.0.1` 타임라인 뷰포트(`처음으로` / `끝으로`) 코드 리뷰

### 좋았던 점
- **재생 위치 및 프리뷰 보존**: `VlloTimelineView.showTimelineEdge(atEnd)`가 `playheadMs`나 `player.seekTo()`를 건드리지 않고 `viewportCenterMs`만 이동시키며, 재생 재개 시 `timelineView.followPlayhead()`로 자연스럽게 복귀하는 흐름이 깔끔합니다.
- **즉시 스크럽 이어하기**: 뷰포트가 양 끝으로 이동한 상태에서 타임라인을 드래그하면 `targetMs = (visibleCenterMs + deltaMs)`로 자연스럽게 해당 위치부터 스크럽이 시작되고 `viewportCenterMs = null`로 해제되는 점이 직관적입니다.

### 보완 제안 (Edge Cases)
1. **뷰포트 이동 중 화면 중앙 기준선 vs 실제 Playhead 구분**:
   - 현재 `onDraw`에서 `val playheadX = msToX(playheadMs, centerX)`로 실제 재생선을 그리기 때문에, `처음으로`/`끝으로`를 눌렀을 때 실제 재생선(`playheadMs`)이 화면 밖으로 벗어나면 타임라인 중앙에 흰색 세로선이 사라진 것처럼 보일 수 있습니다.
   - **제안**: `viewportCenterMs != null`일 때도 화면 중앙(`centerX`)에 얇은 반투명 기준선(또는 점선)을 표시하거나, 이후 사용자가 스크럽할 때 기준점을 쉽게 인지할 수 있도록 하면 UX가 더 명확해집니다.
2. **뷰포트 이동 상태에서 클립 단순 탭(`!isDragging`) 시 동기화**:
   - `VlloTimelineView.kt` 555~566행에서 드래그 없이 클립만 탭했을 때 `selectedClipIndex`는 바뀌지만 마지막에 `listener?.onScrubEnd(playheadMs)`가 호출되면서 `EditorActivity`가 여전히 이전 `playheadMs` 기준 클립에 `seekPlayerToTimelineMs(playheadMs)`를 수행합니다.
   - 만약 의도가 "단순 탭으로도 해당 클립 선택 + 재생선 유지"라면 `onScrubEnd(playheadMs)`에서 `selectedClipIndex`의 회전/배속 UI가 덮어씌워지지 않도록 확인이 필요합니다.

---

## 3. 작업 준비 중인 `ClipTransformGeometry` & `positionX/Y` 설계 리뷰 (핵심)

Codex가 새로 추가한 [ClipTransformGeometry.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/ClipTransformGeometry.kt)와 [VideoModels.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoModels.kt)의 `positionX`, `positionY` 확장을 검토한 결과입니다.

### ① 행렬 수식 검증 (`ClipTransformGeometry.matrixValues`)
```kotlin
return floatArrayOf(
    sx * c, sy * s / canvasAspectRatio, 2f * clip.positionX,
    -sx * s * canvasAspectRatio, sy * c, -2f * clip.positionY,
    0f, 0f, 1f
)
```
- **수식 정확도**: Media3의 Y-up 정규화 좌표계(`[-1, 1] × [-1, 1]`)에서 `[ 이동(positionX, -positionY) ] ∘ [ 시계방향 회전(rotationDegrees) ] ∘ [ 스케일 및 좌우반전(sx, sy) ]` 순서가 Android `View`(`playerView.scaleX/Y` → `rotation` → `translationX/Y`)와 **수학적으로 정확히 일치**합니다.
- 특히 비정방형 캔버스(`canvasAspectRatio = outWidth / outHeight`)에서 회전 시 종횡비 왜곡(shearing)을 보정하는 `sy * s / canvasAspectRatio` 및 `-sx * s * canvasAspectRatio` 항이 정확히 들어가 있습니다.

### ② 후속 연결 시 반드시 지켜야 할 3가지 기술 체크포인트 (Important for Codex)

1. **[VideoExporter.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoExporter.kt) 이펙트 적용 순서 (`Presentation` → `MatrixTransformation` 순서 필수)**:
   - 기존 `VideoExporter.kt`에서는 `ScaleAndRotateTransformation`이 `Presentation.createForWidthAndHeight(outWidth, outHeight, LAYOUT_SCALE_TO_FIT)` **앞**에 있었습니다.
   - 하지만 `ClipTransformGeometry.matrixValues(clip, canvasAspectRatio)`는 프레임이 이미 출력 캔버스 비율(`canvasAspectRatio = outWidth.toFloat() / outHeight.toFloat()`)로 맞춰진 상태를 전제로 합니다.
   - 따라서 `MatrixTransformation`을 사용할 때는 **반드시 `Presentation.createForWidthAndHeight(...)`를 먼저 추가한 뒤 그 다음 이펙트로 `MatrixTransformation`을 추가**해야 원본 비율과 다른 클립에서도 회전/이동 좌표가 프리뷰와 100% 일치합니다.

2. **[EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt) 프리뷰 `translationX / translationY` 적용 기준**:
   - `positionX`, `positionY`가 출력 캔버스 대비 비율(`-1f ~ 1f`)이므로, `applyClipTransformToPreview(clip)`에서 아래와 같이 `aspectContainer`의 크기를 기준으로 픽셀 변환을 적용해야 합니다:
     ```kotlin
     playerView.translationX = clip.positionX * aspectContainer.width
     playerView.translationY = clip.positionY * aspectContainer.height
     ```
   - `aspectContainer`의 레이아웃이 완료되기 전(`width == 0`)에 호출될 수 있으므로 `aspectContainer.post { ... }` 또는 `OnLayoutChangeListener`로 보정해 주면 안전합니다.

3. **[VlloTransformOverlayView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VlloTransformOverlayView.kt) 가이드 박스 중심 이동 및 1손 드래그 Pan 제스처 분리**:
   - 가이드 박스 중심 `(cx, cy)`도 `cx = width / 2f + currentPosX * canvasW`, `cy = height / 2f + currentPosY * canvasH`로 함께 이동해야 회전 핸들이 영상 위치를 따라갑니다.
   - 한 손가락 터치 시 **모서리 핸들 근처**를 잡으면 기존처럼 **회전+크기 조절**, **가이드 박스 안쪽(중심부)**을 드래그하면 **위치 이동(Pan: `positionX`, `positionY`)**으로 분기하면 VLLO와 동일한 조작감을 구현할 수 있습니다.

---

## 4. 상호 참조 문서
- 당일 워크로그: [WORKLOG_2026-11-22.md](file:///c:/work/projects/퀵비디오/WORKLOG_2026-11-22.md)
- 1.0.1 릴리스 노트: [docs/releases/1.0.1.md](file:///c:/work/projects/퀵비디오/docs/releases/1.0.1.md)
