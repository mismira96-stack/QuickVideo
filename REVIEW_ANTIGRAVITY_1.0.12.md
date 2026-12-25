# QuickCut 1.0.12 / code 13 — Antigravity 변경 리뷰

> 첫 리뷰 이후 안티의 수정이 들어왔다. 최신 판단은 문서 끝 **3차 모니터링 및 수정 완료 확인**을 따른다. 1·2차 지적은 후속 코드 및 테스트에서 보완 확인했으며, 실기기·최종 AAB 검증 한계는 별도 기록했다.

## 범위와 결론

기준: HEAD `daf41f3`(1.0.11) 이후 미커밋 작업본. 음악 구간 자동 감지·인라인 패널·일괄 컷 편집·트림 드래그 변경을 검토했다. 구현 코드와 APK/Drive/Play는 변경하지 않았다.

**출시 전 P1 2건을 우선 해결할 것을 권장한다.** 단위 테스트 성공만으로 비동기 결과의 클립 귀속이나 새 네이티브 SDK의 16KB 호환성이 검증되지는 않는다.

## [P1] 삭제된 분석 대상의 결과를 현재 다른 영상에 적용할 수 있음

- 위치: `app/src/main/java/com/quickvideo/app/MusicCutPanelController.kt:366–370`, `:299–323`, `:612–627`.
- 분석은 특정 `clip.id`와 URI를 캡처해 백그라운드에서 진행한다. 편집 화면은 계속 조작할 수 있고, 분석 도중 클립 선택·삭제·분할이 가능하다.
- 완료 시 원래 clip ID가 없으면 `?: host.selectedClipIndex()`로 다른 클립을 고르고, **그 영상의 URI가 분석 URI와 같은지 검사하지 않은 채** `bindAnalysis(latestIdx, latestClip, analysis)`를 실행한다.
- 재현 경로: 서로 다른 원본 A/B를 추가 → A에서 음악 분석 시작 → 분석 완료 전 A 삭제 → 남은 B에 A의 결과가 표시됨 → `음악만 남기기`나 `경계 분할`을 누르면 B가 A의 음악 시간 기준으로 편집된다. 취소(Undo)는 가능하지만 사용자가 보존하려던 B 구간을 잘못 제거할 수 있다.
- 선택만 B로 바꿔도 진행 중에는 `onTimelineStateChanged()`가 갱신하지 않고, 완료 후 A를 다시 바인딩한다. 화면의 선택 클립과 패널의 적용 대상이 달라지는 혼동도 있다.
- 최소 수정 방향: 분석 세대/요청 ID와 source URI를 보관하고 완료 시 현재 대상을 재검증한다. 삭제된 ID의 결과는 URI 캐시에만 넣고 현재 선택 영상으로 대체 바인딩하지 않는다. 선택 클립이 같은 source URI면 그 클립의 현재 trim 범위로 다시 계산하고, 다르면 해당 클립 분석 안내로 전환한다. 버튼 실행 직전에도 activeClipId·URI·현재 인덱스 일치를 확인한다. 취소된 작업의 지연 progress UI 갱신도 요청 ID로 거부한다.
- 검증 필요: 분석 중 다른 원본 선택 / 대상 삭제 / 대상 분할 / Undo / 닫기 후 다른 원본에서 재시작. 특히 A의 분석 결과로 B의 컷을 변경하지 않는지 확인한다.
- 확인 수준: 소스의 잘못된 대체 바인딩 및 편집 호출 경로 확인. 실제 단말 비동기 재현은 이번 리뷰에서 수행하지 않음.

## [P1] 새 TensorFlow Lite 네이티브 라이브러리가 16KB ELF 정렬 미지원

- 위치: `app/build.gradle:56`의 `org.tensorflow:tensorflow-lite:2.16.1` 추가. 정확한 현재 선언은 파일에서 검색 가능.
- 확인한 기존 빌드 산출물: `app/build/outputs/apk/release/app-release-unsigned.apk`(36,260,228 bytes).
- APK 안 실제 ELF64 프로그램 헤더를 .NET ZipFile/BitConverter로 읽은 결과:

```text
lib/arm64-v8a/libtensorflowlite_jni.so LOAD_align=4096,4096,4096
lib/x86_64/libtensorflowlite_jni.so LOAD_align=4096,4096,4096
```

- Google 공식 문서는 16KB 기기 대응을 위해 네이티브 공유 라이브러리의 ELF LOAD 정렬이 16KB여야 하며, 사전 빌드 SDK도 호환 빌드로 교체해야 한다고 설명한다. 이 앱은 targetSdk 36이다.
- 영향: 일반 4KB 실기기에 설치되거나 JVM 테스트가 통과해도 16KB 기기 호환성을 보장하지 못한다. 현재 dependency와 산출물 그대로 프로덕션 제출은 권장하지 않는다. 이번에 Play 업로드를 시도하거나 실제 기기 로딩 실패를 재현한 것은 아니다.
- 최소 수정 방향: 실제 16KB 호환 네이티브 라이브러리를 제공하는 런타임으로 교체하거나 호환 옵션으로 빌드한다. `noCompress`/zipalign 변경만으로 ELF 내부 LOAD 정렬은 바뀌지 않는다. 교체 후 YAMNet 입출력 계약과 추론 결과도 확인한다.
- 검증 필요: 최종 서명 AAB/APK의 모든 64비트 `.so` ELF 정렬, APK ZIP 정렬, 16KB 에뮬레이터/기기의 설치·앱 실행·음악 분석. 위 검사는 현재 APK의 ELF만 확인한 것으로 ZIP 정렬과 최종 AAB까지 합격했다는 뜻이 아니다.
- 근거: [Android 공식 16KB 페이지 크기 지원 안내](https://developer.android.com/guide/practices/page-sizes).

## [P2] 잘린 구간을 핸들로 복원하는 동안 미리보기는 기존 trim 범위에 갇힘

- 위치: `app/src/main/java/com/quickvideo/app/EditorActivity.kt:692–699`.
- 드래그 중 모델의 새 trimStart/trimEnd는 갱신하지만, 플레이어는 드래그 시작 전 ClippingConfiguration을 그대로 사용한다. seekOffset도 `trimBaseSourceStartMs`와 `trimBaseSourceEndMs` 범위로 제한한다.
- 예: 소스 30초 중 10–20초만 남긴 클립의 왼쪽 핸들을 5초까지 복원해도 `(5-10).coerceIn(0,10)`은 0이라 미리보기는 소스 10초를 표시한다. 오른쪽을 25초까지 복원해도 예전 20초 경계를 넘어 볼 수 없다. 타임라인/시간 표시는 바뀌므로 표시와 영상이 일치하지 않는다.
- 손을 놓으면 플레이리스트를 다시 만들어 최종 trim은 반영된다. 즉, 최종 파일의 trim 계산 오류가 아니라 복원 드래그 중 확인 기능의 누락이다.
- 최소 수정 방향: 트림용 미리보기는 원본 시간 기준으로 새 경계까지 접근 가능하게 준비하거나, 드래그 시작 시 미리보기 범위를 확장한 뒤 정확한 원본 오프셋으로 seek한다. 확정 시 기존 재생목록 복귀 및 블러 타이밍·배속·음소거 동기화를 함께 확인한다.
- 검증 필요: 이미 자른 클립의 좌/우 복원, 더 잘라내기, 배속 적용, 블러 적용, 선택 클립과 실제 재생 클립이 다른 상태. 이번 리뷰에서 실기기 미리보기는 검증하지 않음.

## 테스트 및 이전 리뷰 확인

- 실행: `:app:testDebugUnitTest :app:testReleaseUnitTest` → **BUILD SUCCESSFUL**, 49 tasks 중 4 executed / 45 UP-TO-DATE.
- Release XML: **38 tests / failures 0**. Debug task는 기존 결과 재사용.
- 새 테스트는 합성 FrameScores 세그멘테이션, 음악 경계 분할/구간 유지, 왼쪽 트림 좌표 계산을 확인한다. 비동기 선택·삭제, 실제 MediaCodec/YAMNet 추론, 16KB 로딩, 트림 복원 미리보기는 포함하지 않는다.
- 이전 1.0.9 리뷰의 저장 순서 보호는 `AtomicLong` 세대 번호가 들어간 현재 코드에서 확인했다. 이번 diff의 주된 위험은 새 분석 결과의 귀속과 네이티브 의존성이다.
- 단말/에뮬레이터 신규 실행, 원격 Drive 파일 일치 확인, 배포는 이번 리뷰에서 수행하지 않음.

## 권장 적용 순서

1. 분석 결과의 클립 ID/URI/요청 세대 검증 및 삭제·선택 변경 회귀 확인.
2. 런타임 16KB 호환성 확보와 실제 음악 분석 검증.
3. 트림 복원 중 미리보기 보완 후 사용자의 실기기 확인.

수정 범위 합의 후 구현하고, 사용자 실기기 확인 전 출시하지 않는 기존 지시를 유지한다.

## 2차 추가 리뷰 — 안티 1차 지적 반영 후 작업본

### 이전 항목 해결 확인

- **분석 대상 삭제/직접 선택 변경:** `requestGeneration`, `MusicCutTargetResolver`, 완료 시 선택 URI 검사, 실행 직전 clip ID/URI 검사 및 순수 helper 회귀 테스트가 추가됐다. 기존의 삭제된 clip ID를 다른 URI로 대체 바인딩하던 분기는 제거됐다. 다만 아래 자동 재생 전환 경로가 별도로 남아 있다.
- **16KB ELF 정렬:** 의존성이 `com.google.ai.edge.litert:litert:1.4.2`로 변경됐다. 현재 release APK의 `arm64-v8a`와 `x86_64` `libtensorflowlite_jni.so` LOAD 정렬을 재측정해 각각 `16384,16384,16384` 확인. 최초 4096 정렬 지적은 이 산출물 기준 해결. 최종 AAB ZIP 정렬과 16KB 기기 실제 추론은 여전히 미검증.
- **트림 복원 미리보기:** 기존 trim 밖으로 확장하면 원본 전체 MediaItem으로 임시 전환하고, 종료 시 전체 플레이리스트로 복귀하는 코드가 추가됐다. 기존 범위에 clamp되던 문제는 코드상 보완됐다. 블러·다중 클립 조합에서 실기기 화면 확인은 미수행.

### [P1] 자동 재생으로 다음 클립에 넘어가면 음악 패널이 이전 클립에 남음

- 위치: `EditorActivity.kt:208–221`, `MusicCutPanelController.kt:635–661`.
- `onMediaItemTransition()`은 재생 중 `selectedClipIndex`와 타임라인 선택을 바꾸지만 음악 패널의 `onTimelineStateChanged()`를 호출하지 않는다. `updateClipInfoUi()`에도 해당 연결이 없다.
- 재현 경로: 서로 다른 원본 A/B → A 분석 완료 후 음악 패널을 연 채 재생 → 자동으로 B에 진입 → 타임라인과 선택 표시는 B인데 음악 칩과 하이라이트/activeClipId는 A에 남음 → `음악만 남기기` 또는 `경계 분할`을 누르면 A를 편집한다.
- 새 `resolveActionTarget()`은 바인딩된 A가 아직 목록에 있고 URI가 일치하면 통과한다. 사용자가 현재 선택한 클립이 A인지까지 검사하지 않으므로 이 경로를 막지 못한다. Undo는 가능하지만 화면의 편집 대상과 실제 변경 대상이 다른 문제다.
- 제안: 자동 재생 전환을 포함한 모든 선택 변경을 동일한 패널 동기화 경로로 연결하고, 컷 적용 직전에 선택된 clip ID/URI와 바인딩된 대상의 일치도 검사한다. 다른 영상이면 적용을 차단하고 현재 클립 안내/분석 결과로 전환한다.
- 필요 검증: A 분석 후 재생으로 B 진입, A/B 같은 URI인 분할 클립 사이 전환, 경계 직후 일시정지 및 적용, 분석 진행 중 자동 전환. 코드 호출 누락을 확인했으며 단말 재현은 미수행.

### [P2] 트림 후 음악 체크 상태를 배열 인덱스로 유지해 다른 구간이 선택됨

- 위치: `MusicCutPanelController.kt:323`, `:459–469`.
- 같은 clip ID/URI의 trim만 바뀌면 `resetSelection=false`로 다시 bind한다. `visibleMusicSegments()`는 새 trim 밖의 구간을 제거해 인덱스를 다시 매기지만, 체크 상태는 이전 인덱스 집합에서 `retainAll(newIndices)`만 수행한다.
- 예: 음악 A=0–10초 / B=20–30초 중 A만 선택해 인덱스 `{0}`을 유지한 상태에서 왼쪽을 15초로 트림한다. A가 사라져 B가 새 인덱스 0이 되므로, 명시적으로 체크 해제했던 B가 자동 선택된다. 선택 A가 제거됐으므로 실제로는 선택이 없어야 한다.
- 이어 `음악만 남기기`를 누르면 사용자가 선택하지 않은 구간이 남게 된다. 반대로 뒤 구간만 선택했다면 그 구간이 살아 있는데도 선택이 사라질 수 있다.
- 제안: 원본 분석 구간의 안정 ID 또는 원본 start/end를 기준으로 선택과 포커스를 저장하고, trim 교집합과 별개로 매핑한다. 인덱스는 렌더링 때만 사용한다.
- 필요 검증: 앞/중간 구간이 trim으로 제거되는 경우, 부분만 잘리는 경우, Undo로 구간 복원. 현재 테스트는 이 체크 상태 매핑을 다루지 않는다.

### [P3] 음악 패널 길이 요약이 선택 클립이 아닌 원본 전체를 표시

- 위치: `MusicCutPanelController.kt:471–499`.
- 구간 개수·칩은 현재 trim과 교집합을 사용하지만 `musicSec`와 `speechSec`는 원본 전체의 `analysis.durationByKindMs()`를 사용한다. 긴 원본에서 잘라낸 10초 클립을 분석하면 개수는 현재 클립 기준인데 시간은 수분 단위로 표시될 수 있다. 배속도 반영하지 않는다.
- 제안: 현재 클립에 겹치는 구간의 시간을 합산하고, 원본 시간인지 편집 후 시간인지 의미를 통일한다. 원본 전체 통계를 의도했다면 해당 범위를 명시한다.

### 긴 영상·취소·블러·저장 추가 확인 범위

- `runInterruptible`의 인터럽트는 decode 루프와 각 PCM window 추론 직전에 검사되고, codec/extractor/interpreter의 finally/use 정리는 존재한다. PCM 전체를 메모리에 모으지 않는 스트리밍 구조라 20분 영상의 샘플 전체 누적 경로는 보이지 않았다. 실제 장시간 부하·취소 지연·특이 codec 검증을 완료했다는 의미는 아니다.
- 음악 분할/남기기는 `clip.copy`로 source 좌표 기반 mosaics·배속·변형을 유지한다. 블러 시간 매핑도 mediaId로 clip을 찾기 때문에 임시 전체 소스의 index 0을 무조건 clip 0으로 매핑하는 구조는 아니다. 이 조합의 실제 출력 프레임 검증은 별도로 필요하다.
- 음악 컷 적용에는 Undo 스냅샷과 playlist 재생성→드래프트 저장 경로가 있다. 이번 확인에서 새로운 확정적 저장 유실 경로를 발견하지는 못했다.

### 재검증 결과와 제한

- `:app:testDebugUnitTest :app:testReleaseUnitTest` BUILD SUCCESSFUL, 49 tasks 모두 UP-TO-DATE(수정 후 기존 결과 재사용).
- Release XML: **39 tests / failures 0**. 단말 UI/130% 글자·음악/블러 복합 E2E는 미수행.
- 검토한 패널 SHA-256: `961B5D216464E48089FF55797187FC877907744056CD33845F72E6A6271F007F`.
- 검토한 Activity SHA-256: `DB5A9DE5E70123FAA0366EC7782B48853A10E322805C51B520731BE1A75F43B8`.
- 이번에도 구현 코드·버전·APK/Drive/Play는 변경하지 않고 리뷰만 보완했다. **자동 재생 전환의 적용 대상 검증을 먼저 보완하고, 체크 상태 매핑 수정 후 사용자 실기기 확인을 권장한다.**

## 3차 모니터링 및 수정 완료 확인

사용자 요청에 따라 작업 중인 소스 변경을 관찰하고, 패널/연산/테스트 수정이 반영된 뒤 테스트·작업 기록·APK 해시를 대조했다. 중간에 일부 파일만 반영된 상태는 완료본으로 평가하지 않았다.

### 2차 지적 해결 확인

- **P1 자동 재생 대상:** `onMediaItemTransition()`에서 선택 클립을 변경한 뒤 패널을 동기화한다. `resolveActionTarget()`도 `selectedIndex`를 받아 현재 선택된 클립의 ID/URI와 패널 대상을 함께 검증한다. render/split/keep 호출부 모두 새 검증을 사용한다. 미선택 A가 여전히 목록에 남아 있어도 B 선택 상태의 A 적용은 거부하는 회귀 assert가 추가됐다.
- **P2 체크 상태:** `VisibleMusicSpan`이 원본 sourceStartMs/sourceEndMs를 불변 키로 보관한다. 패널은 `selectedSpanKeys`로 선택 상태를 유지하고, 실제 컷에는 현재 보이는 구간과 키의 교집합만 전달한다. 앞 구간이 trim으로 없어져도 체크가 다음 구간으로 밀리지 않는다. 같은 클립의 Undo로 구간이 돌아오는 경우를 위해 보이지 않는 키도 보존한다.
- **P3 길이 요약:** `clipDurationByKindMs()`가 현재 trim 범위의 교집합을 합산하고 배속으로 나눈 편집 시간 기준으로 요약한다. 원본 전체 길이 혼용이 제거됐다.
- 추가된 테스트는 A 제거 후 B가 인덱스 0이 되어도 미선택 유지, 2배속/trim 요약 길이, 현재 선택과 패널 대상 불일치 거부를 확인한다.

### 검증 결과

- `:app:testDebugUnitTest :app:testReleaseUnitTest :app:lintVitalRelease` → **BUILD SUCCESSFUL**, 54 tasks 중 lintVitalRelease 1 executed / 53 UP-TO-DATE.
- Debug/Release XML 각각 **40 tests / failures 0 / errors 0**. 테스트 본체는 안티가 직전 실행한 수정 후 결과를 재사용했음을 명시한다.
- 안티 작업 기록에 디버그/릴리스 빌드·Drive 최종 APK 동기화 완료가 남은 것을 확인했다.
- 다음 세 파일의 SHA-256이 모두 동일함을 실제 파일 읽기로 확인:
  - 로컬 `app/build/outputs/apk/debug/app-debug.apk`
  - `G:/내 드라이브/퀵비디오-latest.apk`
  - `G:/내 드라이브/Codex APK/QuickCut-1.0.12-code13-final-20261225.apk`
  - 공통 SHA-256: `5B626326C051FF1265E5F626227C5D0A7678E4A70369AC0F39055B6C10241A44`.
- 로컬 release unsigned APK: `92100FEE2EBA784C6010270B67EC7EE5A15F2479C8D278F47237EA3616B15F33`.

### 최종 검토 소스 스냅샷

- MusicCutPanelController: `C4730DDAD583075F95DCC056AB682551DE8C82AE98B57081CC45921439080E8A`
- EditorActivity: `9A2D98E93A5F1C47AFBE6BEF156FB6DDA3D4994CC9E191156E9EF361968AA0CC`
- MusicCuts: `82FA1D2A916648B91EC37BCEE8C9CC704090DD90ACE073FA839FDB7545400535`

### 판단과 남은 확인

**이 스냅샷에서 앞서 보고한 P1/P2/P3는 코드상 보완됐고, 이번 재검토에서 새 확정적 출시 차단 결함은 발견하지 못했다.** 이는 사용자 실기기 검증이나 최종 AAB 배포 승인과 동일하지 않다.

- 사용자 폰에서 음악 분석→자동 다음 클립 전환→컷 적용, 앞 음악 구간 trim/Undo 후 체크 유지, 블러 적용 클립의 trim 복원 및 영상 저장 결과를 확인한다.
- 130% 글자 GUI, 실제 긴 레슨 영상의 감지 품질/과분할, 최종 AAB ZIP 정렬·16KB 기기 실제 추론은 이번 모니터링에서도 미검증.
- 현 작업은 리뷰 문서만 갱신했다. 제품 소스/Drive APK/Play 상태를 수정하거나 출시하지 않았다. 사용자 실기기 확인 전 출시하지 않는 기존 지시를 유지한다.
