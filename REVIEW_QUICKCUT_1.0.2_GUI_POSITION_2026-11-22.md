# QuickCut (퀵컷) — `1.0.2` GUI 1차 및 영상 위치 이동(Pan) 후속 크로스 리뷰

> **문서 상태**: Antigravity 2차 코드·검증 리뷰 완료 (Ready for Codex & Real-Device Check)
> **작성일자**: 2026-11-22
> **검토 대상**:
> - [docs/WORKLOG-2026-11-22-GUI.md](file:///c:/work/projects/퀵비디오/docs/WORKLOG-2026-11-22-GUI.md) 및 [WORKLOG_2026-11-22.md](file:///c:/work/projects/퀵비디오/WORKLOG_2026-11-22.md)
> - 구현 파일: [ClipTransformGeometry.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/ClipTransformGeometry.kt), [VideoExporter.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VideoExporter.kt), [VlloTransformOverlayView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VlloTransformOverlayView.kt), [EditorActivity.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorActivity.kt), [VlloTimelineView.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/VlloTimelineView.kt), [EditorExportDialogs.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorExportDialogs.kt), [EditorUi.kt](file:///c:/work/projects/퀵비디오/app/src/main/java/com/quickvideo/app/EditorUi.kt)
> - 테스트/검증: [ClipTransformGeometryTest.kt](file:///c:/work/projects/퀵비디오/app/src/test/java/com/quickvideo/app/ClipTransformGeometryTest.kt), [EditorReviewInstrumentation.kt](file:///c:/work/projects/퀵비디오/app/src/androidTest/java/com/quickvideo/app/EditorReviewInstrumentation.kt), `docs/screenshots/gui-2026-11-22/`

---

## 1. Codex 요청 5대 집중점 점검 결과 요약

| 집중 점검 항목 | 판정 | 상세 결과 |
| :--- | :---: | :--- |
| **1. `Presentation` → `MatrixTransformation` 합성 순서 및 프리뷰 정합성** | **PASS (단, 90° 회전 엣지케이스 1건 발견)** | • `0°` 및 일반 확대/이동(`1.6x`, `-15% Y`)에서 프리뷰와 추출 MP4 프레임 평균 RGB 오차 `1.22 / 255`로 정합성 우수.<br>• **주의할 엣지케이스 1건**: 아래 **2절 ①번(90° 회전 시 `effectiveWidth/Height` 스왑으로 인한 2중 축소 문제)** 확인 필요. |
| **2. 클립 명시 선택 · 삭제 대상 일치 · Undo 복원** | **PASS (보완 팁 1건)** | • `EditSnapshot(clips, selectedId, playheadMs)` 도입 및 `performDeleteSelectedClip()`에서 `selectedClipIndex = timelineView.selectedClipIndex` 동기화로 분할 후 선택 삭제/Undo 복원이 정확함.<br>• **보완 팁**: 아래 **2절 ②번(재생선과 다른 클립을 단순 탭해 변형할 때의 프리뷰 프레임 불일치)** 참고. |
| **3. 손가락 수 전환(2손→1손) · 터치 슬롭 · 더블탭 · Undo 1회 보장** | **PASS (UX 제안 1건)** | • `begin()`이 제스처 시작 시 단 1회만 `onGestureStart`(Undo push)를 호출하고, `ACTION_POINTER_UP`에서 남은 손가락 기준 `baseline()`을 재설정해 점프 현상이 전혀 없음.<br>• **UX 제안**: 아래 **2절 ③번(`회전/크기` 비활성 & `1.0x` 상태에서의 1손 드래그 오작동 방지)** 참고. |
| **4. MediaStore 실패/취소 시 임시 파일 및 Pending URI 정리** | **PASS** | • `transformer.start` 예외, 사용자 즉시 취소, `saveToMediaStore` 복사 실패 시 각각 `tempFile.delete()` 및 `resolver.delete(pendingUri)`가 누수 없이 동작하며 원본 SHA-256 불변 확인. |
| **5. 글자 크기 100% / 130% 레이아웃 및 저장 3단계 다이얼로그** | **PASS** | • `EditorUi` 토큰화, `원본 해상도` 가중치(`1.6f`), `ScrollView` 래핑, 완료 모달의 `영상 보기` / `공유하기` / `닫기` 3버튼 구성을 `font100`/`font130` 캡처로 모두 확인 완료. |

---

## 2. 핵심 기술 발견 사항 및 후속 보완 포인트 (Important for Codex)

### ① [중요] 90° 회전(또는 45°~135° 회전) 시 `effectiveWidth / effectiveHeight` 스왑과 `Presentation(LAYOUT_SCALE_TO_FIT)`의 충돌
- **현상 분석**:
  - `VideoModels.kt`에서 `rotationDegrees`가 `45°..135°` 또는 `225°..315°`일 때 `isQuarterTurn = true`가 되어 `effectiveWidth`와 `effectiveHeight`가 서로 바뀝니다 (예: 세로 `1080×1920` 영상이 90° 회전 시 `effectiveWidth = 1920, effectiveHeight = 1080`).
  - 이에 따라 `AspectRatioOption.AUTO`(`비율: 원본`)일 때:
    1. **미리보기(`EditorActivity.updateAspectContainerRatio`)**: 사용자가 각도를 `44°`에서 `45°`로 드래그하는 순간(또는 `↻ 90°` 버튼을 누르는 순간), `aspectContainer` 비율이 갑자기 세로(`9:16`)에서 가로(`16:9`)로 뒤집힙니다. 그런데 `playerView` 안의 ExoPlayer 원본 스트림은 회전되지 않은 세로(`9:16`) 영상이므로, 가로(`16:9`) `aspectContainer` 안에 세로 영상이 `FIT`되면서 높이가 `16:9` 컨테이너 높이에 맞춰져 **영상 크기가 `9/16 (56.25%)`로 작아진 상태에서 `playerView.rotation = 90f`가 적용**됩니다. 결과적으로 상하좌우 4면에 모두 검은 여백(Windowbox)이 생깁니다.
    2. **추출(`VideoExporter.exportProject`)**: `computeOutputDimensions`가 `1920×1080`을 반환하고, `Presentation.createForWidthAndHeight(1920, 1080, LAYOUT_SCALE_TO_FIT)`가 **회전 전의 `1080×1920` 원본 프레임**을 먼저 `1920×1080`에 맞춰 좌우 검은 여백이 있는 `608×1080` 이미지로 축소합니다. 그 직후 `MatrixTransformation`이 90° 회전시키므로, 추출된 `1920×1080` MP4에서도 중앙에 `1080×608` 크기로 작게 회전된 영상이 나오고 4면이 검은 여백으로 남게 됩니다.
- **해결 방안 (2가지 중 선택)**:
  - **방안 A (VLLO 방식 — 권장)**: 프로젝트 캔버스 비율(`AUTO`)은 첫 클립의 원본 비율(`width / height`)로 고정해 `45°`를 넘거나 `90°`로 회전해도 캔버스가 갑자기 뒤집히지 않게 유지하거나,
  - **방안 B (90° 회전 시 가로 캔버스 전환을 유지할 경우)**: `isQuarterTurn`으로 캔버스가 `width × height`에서 `height × width`로 바뀐 경우에는 `Presentation(LAYOUT_SCALE_TO_FIT)`으로 인해 발생한 축소 비율(`max(W, H).toFloat() / min(W, H).toFloat()`, 예: `1920f / 1080f = 1.7778f`)만큼 기본 스케일을 보정해 주어야 90° 회전 후에도 가로 화면을 꽉 채우게 됩니다.

### ② 재생선(`playheadMs`) 위치와 다른 클립을 단순 탭(`seek = false`)하여 선택한 뒤 회전/크기/반전을 조작할 때의 화면 표시
- **현상 분석**:
  - `VlloTimelineView`에서 드래그 없이 다른 클립(예: 재생선은 클립 2에 있는데 클립 1을 단순 탭)을 선택하면 `onClipSelected(0)`가 호출되고 `onScrubEnd(playheadMs, seek = false)`로 재생선은 클립 2에 그대로 남습니다.
  - 이때 `onClipSelected(0)` 내부의 `applyClipSpeedToPlayer(0)` → `applyClipTransformToPreview(clips[0])`가 호출되어, **화면의 비디오 프레임은 여전히 클립 2의 장면인데 `playerView`의 회전·크기·이동은 클립 1의 값으로 바뀌어 보이는 상태**가 됩니다.
- **제안**:
  - 단순 탭으로 다른 클립을 선택했을 때는 타임라인 선택만 바꾸고 프리뷰 변환(`applyClipTransformToPreview`)은 현재 `player.currentMediaItemIndex` 클립을 유지하거나, 반대로 사용자가 `회전/크기` 또는 `좌우반전`을 누를 때 선택된 클립이 현재 재생선 클립과 다르면 재생선을 해당 클립으로 이동시켜 실제 편집 중인 클립 화면을 보여주는 것이 안전합니다.

### ③ `VlloTransformOverlayView`에서 `회전/크기` 패널이 닫혀 있을 때(`guide == false`)의 1손가락 Pan 동작 범위
- 현재 `guide == false`일 때도 프리뷰 위에서 한 손가락으로 드래그하면 항상 `offsetX`, `offsetY`가 변경됩니다 (`scale == 1.0f`일 때도 영상이 밀려 검은 여백이 노출됨).
- 만약 사용자가 실수로 프리뷰 영역을 스와이프해 영상 위치가 틀어지는 것을 방지하려면:
  - `if (!guide && scale <= 1.01f && offsetX == 0f && offsetY == 0f)`일 때는 1손가락 드래그 Pan을 무시하고(2손가락 핀치 확대나 `회전/크기` 모드 활성화 시에만 1손가락 Pan 허용), 이미 확대(`scale > 1.01f`)되어 있거나 `guide == true`일 때만 1손가락 Pan이 동작하도록 하면 실사용 오조작을 크게 줄일 수 있습니다.

---

## 3. 실기기 테스트 지원 조치 (구글 드라이브 동기화 완료)
- 현재 물리 단말(`R5KL503VHQR`)이 USB에 연결되어 있지 않아, 사용자께서 폰으로 바로 설치해 실기기 테스트를 진행하실 수 있도록 확인용 APK(`QuickCut-1.0.2-GUI-position-review.apk`, SHA-256 `ED37CB6A...`)를 구글 드라이브 두 곳에 업로드해 두었습니다:
  - `G:\내 드라이브\퀵비디오-latest.apk`
  - `G:\내 드라이브\Codex APK\QuickCut-1.0.2-GUI-position-review.apk`
