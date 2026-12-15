# Timer 앱 — 리부팅 후 상태 복구 및 정책 준수 유지보수 설명서

> **목적:** 향후 AI나 개발자가 `ClockService.kt`, `ClockPersistReconciler.kt`, `TimerFragment.kt`, `StopwatchFragment.kt`, `StopwatchSecondFragment.kt`, `AndroidManifest.xml`을 수정할 때, **재부팅 후 시간 튐(예: 287시간 버그) 재발**과 **Google Play / Android 15+ `BOOT_COMPLETED` 포그라운드 서비스 정책 위반**을 방지하기 위한 지침서입니다.  
> **기준 버전:** `versionCode 99` (`99.0`)  
> **패키지:** `com.krdonon.timer`

---

## 1. 정책 원칙 (`BOOT_COMPLETED` → FGS 절대 금지)

Android 15 (API 35) 이상을 타겟(`targetSdk = 37`)으로 하는 앱은 `BOOT_COMPLETED` 브로드캐스트 리시버에서 `mediaPlayback` 타입의 Foreground Service(`ClockService`, `AlarmService`, `WeekdayAlarmService`)를 시작할 수 없으며, Google Play 정책 위반 및 `ForegroundServiceStartNotAllowedException` 원인이 됩니다.

따라서 `AndroidManifest.xml`에는 **`RECEIVE_BOOT_COMPLETED` 권한과 `BootReceiver`를 두지 않습니다.**

```text
허용:
  재부팅 후 사용자가 앱(또는 서비스)을 실행할 때
  → ClockPersistReconciler가 벽시계(wall-clock) 기준으로 지속 저장 상태를 보정한 뒤 복구

금지:
  BOOT_COMPLETED 리시버에서 startForegroundService()로 ClockService/알람 서비스 기동
```

> **사용자 안내 사항 (설계상 한계):** `BOOT_COMPLETED`를 쓰지 않으므로 기기 재부팅 직후 **앱을 한 번도 열지 않은 상태**에서는 OS가 `AlarmManager` 예약을 비우기 때문에 알람이 백그라운드에서 자동 복구되지 않습니다. 재부팅 후 앱을 한 번 열면 즉시 모든 상태와 요일 알람이 정상 복구됩니다.

---

## 2. 과거에 발생했던 실제 버그 (287시간 버그)

### 증상
1. 가동 시간이 긴(예: 약 288시간 켜져 있던) 기기에서 40분 타이머를 실행한 채 휴대폰을 재부팅함.
2. 재부팅 후 앱을 열자:
   - **상단 알림바**: `287:33:09` (종료 예정 `오후 12:41`는 정상)
   - **앱 화면**: `00:23:33.478` (정상처럼 보임)
3. 그 상태에서 앱 내 `일시정지`를 누르자 앱 화면까지 `287:20:34.132` / `12월 27일`로 망가짐.

### 근본 원인
1. `SystemClock.elapsedRealtime()`은 **마지막 부팅 이후 경과 시간**이므로 기기가 재부팅되면 `0`으로 초기화됩니다.
2. 반면 `SharedPreferences(clock_persist_prefs)`의 `timer_end_elapsed`는 디스크에 유지되므로, 재부팅 전 값(예: `288h`)이 그대로 남아 있습니다.
3. 재부팅 후 `ClockService.restorePersistedState()`가 `savedEndElapsed - SystemClock.elapsedRealtime()`을 계산하면서 `(288h) - (약 2m) = 287시간`이 산출되었습니다.
4. `TimerFragment.restoreMainState()`는 `timer_end_wall`(`System.currentTimeMillis()`)을 우선 사용해 처음엔 정상이었으나, `일시정지` 시 `ClockService.pauseTimer()`가 손상된 `currentTimerRemainingMs()` 값을 `pausedRemainingMs`로 확정해 UI로 브로드캐스트하면서 앱 화면까지 오염되었습니다.
5. 동일한 `elapsedRealtime()` 의존 버그가 **보조 타이머(`endElapsed`)**와 **스톱워치 1/2(`stopwatch_base`, `stopwatch2_base`)**에도 존재했습니다.

---

## 3. 해결 아키텍처 (`ClockPersistReconciler`)

핵심 파일: `app/src/main/java/com/krdonon/timer/ClockPersistReconciler.kt`

### 3.1 부팅 세션 기록 및 재부팅 감지
`ClockService`가 타이머/스톱워치/보조 타이머 상태를 `clock_persist_prefs`에 저장할 때마다 반드시 `ClockPersistReconciler.stampBootMarker()`를 호출해 두 가지 기준표를 함께 저장합니다.

- `saved_boot_count`: `Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)` (부팅할 때마다 +1 증가, 시스템 시간 변경에는 불변)
- `saved_elapsed_at_persist`: 저장 시점의 `SystemClock.elapsedRealtime()`

재부팅 판정 조건 (`detectReboot`):
1. `currentBootCount > 0 && savedBootCount > 0 && currentBootCount != savedBootCount` → **확실한 재부팅**
2. `savedElapsedAtPersist > 0L && currentElapsed < savedElapsedAtPersist` → **확실한 재부팅** (`BOOT_COUNT` 미지원 ROM 대비)
3. 레거시 데이터(마커가 없는 구버전 업데이트 직후) 대비 `isElapsedTimelineStale()`: `endElapsed`와 `endAtWall`의 잔여 시간 차이가 60초 이상 어긋나거나, 스톱워치 `base > currentElapsed`인 경우 비정상 값으로 간주해 보정

> **중요:** 같은 부팅 세션(`currentBootCount == savedBootCount`) 내에서는 사용자가 시스템 시계를 수동 변경하더라도 기존대로 단조 시계(`elapsedRealtime`)를 신뢰합니다.

### 3.2 실행 지점 (동기화 순서 보장)
UI와 서비스가 어긋나지 않도록 프로세스 진입 최상단과 각 복원 지점에서 `ClockPersistReconciler.reconcileIfRebooted(context)`를 호출합니다.

1. `TimerApp.onCreate()` (앱 프로세스 최초 생성 시 `MainActivity`/`TimerViewModel`/`TimerFragment`보다 먼저 실행)
2. `ClockService.restorePersistedState()`
3. `ClockService.isMainTimerActive()` / `isExtraTimerActive()` / `hasActiveWork()`
4. `TimerFragment.syncExtraTimersWithService()`
5. `StopWatchFragment.syncFromPersistedStopwatch1IfAny()`
6. `StopwatchSecondFragment.syncFromPersistedStopwatch2IfAny()`

---

## 4. 기능별 재부팅 처리 규칙

| 기능 | 재부팅 전 상태 | 재부팅 후 처리 방식 |
| :--- | :--- | :--- |
| **메인 타이머** | 실행 중 (`!paused`) | `timer_end_wall - nowWall > 0`이면 `timer_end_elapsed = nowElapsed + wallRemain`으로 재계산하고 `clock_sync_prefs`를 갱신, 알람·미리알림·알림바 정상 복구. 이미 만료됐으면 상태 초기화 (`00:00:00.000`, 잠금 시 설정 시간 복원). |
| **메인 타이머** | 일시정지 (`paused`) | `timer_paused_remain`은 상대 시간(ms)이므로 그대로 보존. `pauseTimer()` 시 잔존 `timerEndElapsed`는 `0L`로 정리. |
| **보조 타이머** | 실행 중 (`!isPaused`) | `endAtWall - nowWall > 0`이면 `endElapsed`를 재계산해 복구. 만료됐으면 `clock_persist_prefs`에서 제거하고 ID를 `reboot_expired_extra_ids`에 기록. `TimerFragment`는 잠긴 항목은 원래 시간으로 복원, 미잠금 만료 항목은 목록에서 제거. |
| **보조 타이머** | 일시정지 (`isPaused`) | `pausedRemainingMs` 그대로 보존. |
| **스톱워치 1 / 2** | 실행 중 (`running`) | 시작 시 저장한 벽시계 앵커 `stopwatch_start_wall` / `stopwatch2_start_wall` (`System.currentTimeMillis() - baseElapsed`)을 이용해 `base = nowElapsed - (nowWall - startWall)`로 재계산. `start_wall`이 없는 구버전 데이터는 음수/287시간 오염 방지를 위해 `00:00` 초기화. |
| **스톱워치 1 / 2** | 일시정지 (`!running`) | `accumulated`는 상대 경과 시간(ms)이므로 그대로 보존. |
| **요일 알람** | 활성화(`enabled = true`) | 재부팅 시 OS가 `AlarmManager` 예약을 모두 삭제하므로, 새 부팅 세션에서 앱이 처음 실행될 때 `alarm_reschedule_boot_count`를 확인해 활성 알람 전체를 `AlarmScheduler.scheduleNext()`로 1회 재예약. |
| **24시간 시계 모드** | 활성화(`wall_clock_active`) | `TextClock` 및 `LocalTime.now()`(벽시계)만 사용하므로 재부팅에 의한 시간 왜곡 없음. `MainActivity.onResume()`의 `ClockNotificationManager.restoreIfActive()`로 알림 복원. |

---

## 5. 스톱워치 음수 `base` 허용 규칙 (매우 중요)

스톱워치가 재부팅 전 11분 동안 실행되었고 재부팅 후 부팅 경과 시간(`elapsedRealtime`)이 1분(`60,000ms`)이라면, 재계산된 `base`는 다음과 같이 **음수**가 됩니다.

```text
elapsedAcrossReboot = 660,000ms (11분)
nowElapsed          =  60,000ms (부팅 후 1분)
rebasedBase         = 60,000 - 660,000 = -600,000ms  (음수!)
경과 시간 계산       = nowElapsed - rebasedBase = 60,000 - (-600,000) = 660,000ms (정상)
```

Android의 `Chronometer`와 `StopwatchFragment`/`StopwatchSecondFragment` 계산식(`elapsedRealtime - startBaseMs`)은 음수 `base`를 정상 처리합니다.  
**따라서 실행 여부를 판단할 때 `stopwatchBase > 0L` 또는 `base > 0L`로 검사하면 재부팅 후 스톱워치가 `00:00`으로 멈추는 버그가 생깁니다.**

반드시 아래 조건을 유지하세요:
- `ClockService`: `stopwatchJob != null` / `swRunning && (swBase != 0L || swStartWall > 0L)`
- `StopwatchFragment` / `StopwatchSecondFragment`: `running && (base != 0L || startWall > 0L)`
- `buildRunningStopwatchNotification()`: `hasStableBase: Boolean` (`stopwatchJob != null`) 사용

---

## 6. 향후 AI 및 개발자가 절대 하지 말아야 할 것

1. **`AndroidManifest.xml`에 `RECEIVE_BOOT_COMPLETED` / `BootReceiver`를 다시 추가해 FGS를 기동하지 말 것.**
2. **`ClockService`에서 `clock_persist_prefs`를 저장할 때 `ClockPersistReconciler.stampBootMarker()` 호출을 누락하지 말 것.**
   - 누락 시 `saved_elapsed_at_persist`가 오래된 값으로 남아 다음 앱 재시작 때 재부팅으로 오판할 수 있습니다.
3. **스톱워치 실행 여부 판별에 `base > 0L` 조건을 되돌리지 말 것.** (`base <= 0L` 허용 필수)
4. **`TimerApp.onCreate()`의 `ClockPersistReconciler.reconcileIfRebooted(this)` 호출을 `MainActivity.onResume()` 뒤로 미루지 말 것.**
   - `TimerViewModel.init`과 `TimerFragment.onCreateView()`가 `onResume()`보다 먼저 실행되므로 `TimerApp.onCreate()`에서 먼저 보정되어야 합니다.
5. **보조 타이머 만료 추적(`KEY_REBOOT_EXPIRED_EXTRA_IDS`)을 임의로 제거하지 말 것.**
   - 제거 시 재부팅 도중 만료된 미잠금 보조 타이머가 삭제되지 않고 일시정지 상태로 남습니다.

---

## 7. 관련 파일 및 검증

### 관련 소스 및 테스트 파일
```text
app/src/main/java/com/krdonon/timer/ClockPersistReconciler.kt      [재부팅 감지 및 상태 보정 핵심]
app/src/main/java/com/krdonon/timer/TimerApp.kt                    [프로세스 시작 시 최초 보정]
app/src/main/java/com/krdonon/timer/ClockService.kt                [부팅 마커 기록, start_wall 저장, 음수 base 허용]
app/src/main/java/com/krdonon/timer/TimerFragment.kt               [만료 보조 타이머 정리 및 endAtWall > nowWall 체크]
app/src/main/java/com/krdonon/timer/StopwatchFragment.kt           [음수 base 복원 허용]
app/src/main/java/com/krdonon/timer/StopwatchSecondFragment.kt     [음수 base 복원 허용]
app/src/test/java/com/krdonon/timer/ClockPersistReconcilerTest.kt  [재부팅 보정 단위 테스트]
```

### 검증 방법
1. 단위 테스트:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
2. 실기기 수동 회귀 테스트:
   - 메인 타이머(예: 40분), 보조 타이머(잠금/미잠금), 스톱워치 1/2, 요일 알람을 각각 켠 상태에서 기기 재부팅.
   - 재부팅 직후 앱 실행 → 상단 알림바와 앱 화면 숫자가 일치하는지 확인 (`287시간` 등 비정상 숫자 없음).
   - 재부팅 후 일시정지/재개 시 알림바와 앱 화면 시간이 동일하게 유지되는지 확인.
   - 타이머가 만료될 때까지 기다렸다가 재부팅 후 앱 실행 → `00:00:00.000`(잠금 시 설정 시간)으로 깔끔히 정리되는지 확인.
