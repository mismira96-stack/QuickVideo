# QuickCut 1.0.8 / code 9 — 블러 타임바 간소화

## 승인 범위

- 사용자가 실기기 캡처를 보고 큰 하단 패널 제거, 모자이크/블러 선택 제거, 블러만 사용, 타임바에서 구간 조작, 강도 한 줄 유지에 동의.
- 추가 지시: 왼쪽 `왜곡`을 누르면 블러 하나가 즉시 들어가야 함. 별도 `＋ 구간` 단계 제거.
- 기준: 안티 마무리를 포함한 1.0.7 review2 (`E1EDF38A...`). 기존 편집 버튼 배치·타임라인 탐색 정책·다크/블루 톤·GPU 처리·원본 파일·출시 전 실기기 확인 원칙 유지.

## 적용 결과

- 타임바 왼쪽 **왜곡 / 블러** 버튼이 즉시 추가 동작. 현재 재생선의 클립을 먼저 선택하므로 다른 클립이 선택되어 있어도 재생선을 잘못 옮겨 추가하지 않음.
- 새 효과는 항상 BLUR, 기본 길이는 현재 위치부터 최대 3초(클립 끝까지 제한), 기본 강도 50% 또는 직전 선택 값.
- 기존 약 4줄 패널과 종류 선택·구간 칩·시작/끝 버튼 제거. 강도 라벨/슬라이더/완료의 **44dp 한 줄**을 타임바 바로 아래 배치.
- 구간 선택은 막대 터치, 시작/끝은 막대 양끝, 전체 구간 이동은 막대 본문 드래그. 네 모서리 크기 조절/영상 위 위치 이동 유지.
- 타임바 오른쪽 휴지통은 선택 효과만 삭제. 하단 기존 삭제는 영상 클립 삭제로 유지하여 두 동작을 분리하고 접근성 설명 추가.
- 완료는 편집 테두리와 강도 줄만 닫고 효과를 보존. 닫힌 상태에서 막대를 누르면 다시 편집 가능. 다른 위치에서 왼쪽 버튼을 다시 누르면 구간 추가.
- 기존 데이터/Undo와 호환되도록 MOSAIC 모델·셰이더 분기는 보존. 사용자에게 새 종류 선택 UI를 표시하지 않으며, 기존 효과를 일괄 변환하거나 원본을 수정하지 않음.

## 파일 및 함수

- `MosaicEditor.kt`: 간소화 컨트롤러. `add`, `refresh`, `close`, `delete`, `commit`, 범위/강도/오버레이 이벤트 연결. 삭제/강도/구간 조절 Undo 유지. 불필요한 시간 입력 다이얼로그도 제거.
- `EditorActivity.kt`: `setupUi`에서 한 줄 패널을 효과 타임바와 구간 편집 버튼 사이에 삽입. 해당 줄 상하 inset padding 0으로 설정. 기존 Media3/Surface 보완 유지.
- `MosaicModels.kt`: 최대 중첩 오류 안내를 종류 중립 문구로 수정. 시간·좌표·최대 8개 제한 변경 없음.
- `app/build.gradle`: 1.0.8/code9.
- `GuiReview.kt`: 실제 왼쪽 버튼 클릭으로 즉시 BLUR 추가, 반복 추가, 완료 후 효과 보존, 한 줄 강도, 구간 선택/삭제/강도/시간 조절과 Undo 검사 추가. 합성 영상만 사용.
- `MosaicReviewInstrumentation.kt`: 기존 혼합 모자이크/블러 회귀 검사에 새 버튼·삭제·강도 연결 검증 추가. UI 이벤트 사이에 main looper를 처리하도록 구분.

## 검증

- JVM 18개 PASS. Debug/AndroidTest/Release 빌드 및 release lintVital PASS.
- 전용 API36 에뮬레이터에서 100%/130% 모두 `compactBlur=PASS`: 한 번 클릭으로 현재 위치에 BLUR 1개 추가, 반복 추가, 구간 선택, 3개 컨트롤만 포함한 가로 강도 줄, 완료 후 효과 보존, 효과만 삭제, 삭제/강도/구간 시간 변경의 Undo.
- 100%/130% 모두 1.5초 실제 영상 프레임 표시 확인, TextView 높이 초과 추가 검출 없음. 실제 캡처 육안 확인.
- 캡처: [100%](docs/reviews/quickcut-1.0.8/font100/), [130%](docs/reviews/quickcut-1.0.8/font130/). `04b-blur-one-tap.png`는 한 번 클릭 직후, `05-distortion.png`는 선택/강도 줄, `05b-blur-done.png`는 완료 후 넓은 미리보기.
- 로그: `C:/work/releases/QuickVideo/compact-108-verified-build.log`, `compact-108-controls-font100.log`, `compact-108-controls-font130.log`.
- 별도 기존 rapid seek/split/Undo 프리뷰 검사에서는 `TextureView/decoder not ready` 및 `STATE_BUFFERING` 실패가 이번에도 관찰됨(`compact-108-preview*.log`). 첫 실행에서 시간 구간/일시정지 갱신/새 조작·Undo 모델 검증은 통과했으나 마지막 ready 대기 실패, 다음 실행에서는 빠른 seek 중 대기 실패. 이를 해결했다고 주장하지 않으며 기기/앱 중 어느 쪽 문제인지 단정하지 않음.
- 이번 변경은 GPU/추출 로직을 바꾸지 않았고 신규 MP4 인코딩 E2E를 별도 재실행하지 않음. 실기기에서 실제 영상으로 빠른 탐색·영역 정렬·저장 재확인 후 출시.

## 확인용 APK 전달

- `G:\내 드라이브\Codex APK\QuickCut-1.0.8-code9-blur-compact-20261204.apk`
- `G:\내 드라이브\Codex APK\퀵비디오-latest.apk`, `G:\내 드라이브\퀵비디오-latest.apk`도 동일 APK로 갱신. 이전 고유 이름 APK는 보관.
- 설명: `Codex APK\QuickCut-1.0.8-블러-사용법.txt`.
- 패키지 `com.photolab.quickvideo.debug`, 앱 이름 **퀵컷 테스트**, 1.0.8-debug/code9, **20,684,698 bytes**.
- APK 서명 검증 및 세 복사본의 로컬 읽기 SHA-256 일치:
  `F0338A46EE36ED9A94BB3797CB90E6D641F118D0529A8634DA0AF359343E3F0C`.
- Drive FS 쓰기/해시 확인까지 수행. Drive 웹의 원격 동기화 완료 상태는 별도 검증하지 않음.
- Play 미제출. 사용자 실기기 확인 전 출시하지 않음.
