# Kế hoạch tối ưu hiệu năng Novel_Native (06/12/2026)

Nguồn: soát toàn bộ 61 file (~17.6k dòng) theo 3 skill Android của Google trong `.claude/skills/`
(`jetpack-compose-performance`, `anr-audit-and-fix`, `r8-analyzer`) + đối chiếu cấu hình build.
Các phát hiện mức CAO đã được kiểm lại trực tiếp trong mã. Mọi mức độ là suy luận từ đọc mã — **chưa đo** (xem Đợt 0).

## Trạng thái (06/12, nhánh `toi-uu-hieu-nang`, chưa merge main)

- **Đợt 0–4: đã làm**, build + unit test + bản release R8 qua; lái máy ảo không crash. Bỏ lại: 2.3 cache gradient Orb (thân di chuyển mỗi khung), 4.8 AdminReading (không có id duy nhất cho key) + AdminLlm.
- **Đợt 5: đã lên AGP 9.5.3 + Gradle 9.6.1 + built-in Kotlin + DSL mới**, `compileSdk 37.1` (Compose 1.13 bắt buộc). R8 analyzer: shrink/optimize/obfuscate ~97%; luật duy nhất đáng kể là `-keep class com.k2fsa.sherpa.onnx.** { *; }` (2,1% code) — giữ vì JNI đọc field theo tên, thu hẹp phải thử giọng offline trên máy thật. Plugin `androidx.baselineprofile` chưa thử lại (script thủ công vẫn chạy).
- Hành vi đổi có chủ ý: % đọc chỉ nhớ **chương gần nhất mỗi truyện** (prefs `reading_pct`), ghi sau 1,5 giây đứng yên hoặc khi rời màn.
- **Số đo (06/12 tối, máy rảnh, AVD gac_truyen, build type `benchmark` = như release, không debuggable; đo xen kẽ trước `d73c267` / sau, mỗi bên 2 lượt × 3 vòng):**

  | | Đọc: số lần recompose | Đọc: tổng thời gian recompose | Duyệt: tổng recompose | Khởi động lạnh |
  |---|---|---|---|---|
  | Trước | 1961 · 2003 | 584 · 620 ms | 147 · 161 ms | 1867 · 1883 ms |
  | Sau | 1424 · 1403 | 315 · 353 ms | 163 · 121 ms | 1861 · 1854 ms |

  Màn đọc: **−29% số lần recompose, −45% thời gian recompose**, hai khoảng min–max không chồng nhau. Duyệt và khởi động: không khác quá nhiễu. Thời gian mỗi khung (P50 ~26 ms đọc, ~33 ms duyệt) bằng nhau hai bên vì máy ảo vẽ bằng GPU giả lập là sàn — muốn thấy khác biệt khung hình phải đo trên máy thật. Số liệu: `tools/bench/truoc.json`, `tools/bench/sau.json`; đo lại: `toolsench.ps1` (mốc cũ: worktree ở `d73c267` + chép Journey/Bench/bench.ps1 và áp build type benchmark).

Đã sửa trong phiên soát: `Cultivation.kt:513` `ot` → `fun ot()` (HeroStage hết dựng lại mỗi khung).

Ký hiệu mức: **CAO** = chạy mỗi khung/mỗi lần cuộn trên màn hay dùng · **VỪA** = dựng lại màn nóng hoặc cấp phát mỗi khung · **THẤP**.

---

## Đợt 0 — Đo trước khi sửa (nền cho mọi đợt sau)

| # | Việc | Ghi chú |
|---|---|---|
| 0.1 | Thêm `FrameTimingMetric` + `StartupTimingMetric` vào module `:baselineprofile` (cùng `Journey.browse()`) | Đã có macrobenchmark 1.5.0; chỉ thêm 1 lớp test. Chạy trên AVD `gac_truyen` → số P50/P90 khung hình + thời gian khởi động lạnh |
| 0.2 | **Quyết định:** đưa màn đọc vào hành trình đo + baseline profile | Hiện `Journey.kt` cố ý không mở chương (ghi tiến độ + xếp hàng dịch trên prod). Reader là màn dùng nhiều nhất nhưng không được AOT. **Chốt 06/12: chương mẫu cứng, không đăng nhập, không gọi mạng.** `novelId = DEMO_NOVEL (-1)` chỉ nhận khi `BuildConfig.DEBUG` (profile đang sinh từ bản debug): `Api.chapter` trả `Chapter` dựng sẵn (~40 đoạn tiếng Việt dài ngắn khác nhau), Reader bỏ cổng NeedLogin + mọi lệnh gọi server (`request_toc`, `request_translation`, `saveProgress`, widget, prefetch chương kề). Journey mở bằng intent sẵn có của widget (`EXTRA_NOVEL`/`EXTRA_INDEX` → `Screen.Read`), cuộn kiểu cuộn + lật trang + mở TTS. Lưu ý: khi Đợt 5.1 chuyển sang sinh profile từ bản release thì cổng `DEBUG` phải đổi (vd. build type `benchmark` riêng) |
| 0.3 | Bật `StrictMode` (detectDiskReads/Writes, chỉ bản debug) trong `MainActivity.onCreate` | Bắt IO trên main thread cho Đợt 3 |

Xong khi: có bảng số đo trước-sửa lưu trong file này.

## Đợt 1 — Dựng lại mỗi khung hình (lợi lớn nhất, rủi ro thấp)

| # | Chỗ | Mức | Vấn đề | Cách sửa |
|---|---|---|---|---|
| 1.1 | `Orb.kt:371,425,452-459` + `MainActivity.kt:155` | CAO | `mascotGaze` ghi `Mascot.gaze` ở **mọi** pointer event toàn app; Orb đọc trong body → Orb (header Reader, các tab) dựng lại theo từng sự kiện khi cuộn | Body chỉ đọc cờ `gazing` qua `derivedStateOf { Mascot.gaze != null }`; hướng nhìn tính trong `LaunchedEffect { snapshotFlow { … }.collect { look.animateTo(it) } }` với `Animatable<Offset>`. Giữ nguyên hành vi mặt nhìn theo ngón tay |
| 1.2 | `Orb.kt:529` | CAO (đi cùng 1.1) | `onGloballyPositioned` ghi `ctr` vào state mỗi khung khi cuộn (Orb Tu Tiên nằm trong LazyColumn) | Giữ `LayoutCoordinates` qua `onPlaced` trong holder thường, gọi `positionInWindow()` lúc tính hướng nhìn |
| 1.3 | `CultivationBreak.kt:483-529,561` | CAO (khi hộp thoại đột phá mở) | `v`/`clock` ghi mỗi khung, đọc trong `when` của Dialog + truyền Float vào con → cả Dialog dựng lại mỗi khung tới khi đóng | Truyền `{ v }`/`{ clock }`; nhánh `when` dùng `derivedStateOf { v < ResultAt }` |
| 1.4 | `Reader.kt:296` `hl = TtsPlayer.paraAt` | VỪA | Mỗi lần TTS sang đoạn, cả `ReaderScreen` (577 dòng) + mọi đoạn đang hiện dựng lại | Truyền `{ hl }` xuống `ScrollChapter`/`PagedChapter`, so `i == hl()` trong item; `LaunchedEffect(hl)` → `snapshotFlow` |
| 1.5 | `Reader.kt:473` tập `saved` | VỪA | `Notes.all().filter.map.toSet()` mỗi lần dựng lại, Set mới → `ScrollChapter` không bao giờ skip | `remember(s.novelId, s.index) { derivedStateOf { … } }` |
| 1.6 | `Reader.kt:398,434` `pct` | VỪA | `setPct` chạy mỗi lần cuộn qua một đoạn → cả header Reader (Orb, menu) dựng lại | Thanh tiến độ vẽ bằng `drawBehind { pct }`; chữ % tách composable con nhận `() -> Float` |
| 1.7 | `ReaderScroll.kt:178` `abs(over)` | VỪA | `over` ghi mỗi khung khi kéo quá mép → ScrollChapter dựng lại liên tục | `derivedStateOf` cho (hiện/hướng), hoặc banner con nhận `{ over }` |
| 1.8 | `Detail.kt:158` + `SegTabs` (`:552`) | VỪA | Đọc `pager.currentPage + offsetFraction` trong composition → header Detail dựng lại mỗi khung khi vuốt tab | `SegTabs` nhận `() -> Float`, đọc trong `offset {}` |
| 1.9 | `Explore.kt:123,173` HeroCarousel | VỪA | `delta`/chấm trang đọc offset trong composition → carousel dựng lại mỗi khung khi vuốt | Tính `delta` trong `graphicsLayer {}`; chấm vẽ trong `drawBehind` |
| 1.10 | `Orb.kt:464` `primary` animateColor | THẤP | Đổi cảm xúc → Orb dựng lại ~27 khung | Giữ dạng `State`, `lerp` trong Canvas |

Kiểm: 0.1 trước/sau; Layout Inspector đếm recomposition của Orb khi cuộn Tủ truyện (kỳ vọng ~0).

## Đợt 2 — Cấp phát mỗi khung trong pha vẽ (giảm GC, giật khi đang hoạt ảnh)

| # | Chỗ | Mức | Cách sửa |
|---|---|---|---|
| 2.1 | `CultivationBreak.kt:88` `pt()` → `CultivationQi.kt:78-131,176` | VỪA | Hàng trăm `Paint`/`BlurMaskFilter`/`RadialGradient`/`Path` mỗi khung ở tab Tu Tiên. Paint scratch cấp module + `reset()`, cache `BlurMaskFilter` theo bán kính, `Path.rewind()`, `FloatArray` thay `List<Offset>` |
| 2.2 | `Cultivation.kt:539-549`, `drawFormation` (:415-445), `CultivationVariant.kt:43-121` | VỪA | `drawWithCache` cho Brush/PathEffect/list màu phụ thuộc size+màu; chỉ phần theo `t` ở `onDrawBehind` |
| 2.3 | `Orb.kt:709-960` (body/flame/eye/mouth) | VỪA | ~27 Brush/Path mỗi khung trên mọi header. Dùng `scratch` Path sẵn có + `rewind()`, list màu cố định ra top-level, gradient cache theo `primary` |
| 2.4 | `Cultivation.kt:478-484,617-622` (nút tiến, sheen) | VỪA | `drawWithCache` brush cố định + `translate(x)` |
| 2.5 | `CultivationFx.kt:233-246` ItemGlory | VỪA | 1 Path 12 nan + 1 brush trong `drawWithCache`, `rotate(rot)` lúc vẽ |
| 2.6 | `Common.kt:440` shimmer | THẤP | Một transition dùng chung cho cả khung xương + cache Brush |
| 2.7 | `CultivationBreak.kt:479` `loadShaders()` | THẤP | `by lazy` top-level như `HoloShader` |
| 2.8 | `Cultivation.kt:468` transition chạy khi `!ready` | THẤP | Chỉ tạo trong composable con khi `ready` |

## Đợt 3 — Main thread / ANR

| # | Chỗ | Mức | Cách sửa |
|---|---|---|---|
| 3.1 | `Api.kt:128-129` khoá `rp_<truyện>_<chương>` trong prefs "app" | VỪA→CAO với người đọc nhiều | Mỗi chương từng đọc để lại 1 khoá, chỉ xoá khi bỏ truyện khỏi tủ → XML phình, parse trọn lúc `Prefs.init` trên main ở **mỗi lần mở app** (và ở `NotifyJob`). `setPercent` `apply()` mỗi đoạn → ghi lại cả XML, `QueuedWork` xả trên main ở `onStop`/`TtsService.onStartCommand`. Sửa: tách `rp_*` sang prefs riêng (di chuyển dữ liệu cũ 1 lần) + chỉ giữ % chương **gần nhất mỗi truyện** hoặc LRU; ghi % debounce (rời chương / đứng yên 2 giây) |
| 3.2 | `Tts.kt:165-195` `ensure`, `Tts.kt:431` `voices()` | VỪA | `setLanguage`/`voices` là Binder đồng bộ, lần đầu hàng trăm ms, đang chạy trên Main khi bấm nghe. Bọc sau `ok.await()` bằng `withContext(IO)`; `TtsSheet` dùng `produceState` |
| 3.3 | `ReaderPaged.kt:124` `chapterPages` | VỪA | Đo cả chương bằng TextMeasurer trên main mỗi lần mở chương/đổi kiểu chữ. Chuyển `produceState` + `Dispatchers.Default` + TextMeasurer riêng như `prevPages` |
| 3.4 | `Notes.kt:59,94` | THẤP (tăng theo số ghi chú, trần 2000 mục ~1–3 MB) | Nạp nền lúc mở app (như HanViet); `save` chạy IO trên bản chụp |
| 3.5 | `Api.kt:441-450` + `load{}` (`Common.kt:117`) | THẤP | Parse JSON (mục lục ~300 KB) trên Main, 2 lần (CacheOnly rồi mạng). Đưa parse vào trong `withContext(IO)` |
| 3.6 | `Offline.kt:51-65` mở SQLite trong `onCreate` | THẤP | Mở lười trong `io {}` |

Kiểm: StrictMode (0.3) không còn vi phạm ở luồng mở app → đọc chương → bấm nghe; `adb shell run-as com.thanhnb.novelnative ls -l shared_prefs/` trước/sau.

## Đợt 4 — Danh sách và modifier

| # | Chỗ | Mức | Cách sửa |
|---|---|---|---|
| 4.1 | `ReaderScroll.kt:223` `marked(p, terms)` / `glossRanges` (`Reader.kt:525`) | CAO khi bật gạch chân thuật ngữ (mặc định tắt) | Mỗi đoạn vào màn lại trim/distinct/sort ≤200 term. Chuẩn hoá+sort 1 lần `remember(terms)` ở ReaderScreen; `remember(p, terms) { marked(…) }` trong Para |
| 4.2 | `ReaderPaged.kt:188-196` | VỪA | `remember(pageText, terms, hlRange, ps)` cho chuỗi trang |
| 4.3 | `Common.kt:386` `bounceClick` (`Modifier.composed`, 40 chỗ gọi, ~15 trong lazy item: danh sách chương Detail, NovelRow…) | VỪA | Viết lại thành `Modifier.Node` (~50 dòng, chỉ Common.kt, giữ signature). **Chú ý:** mô phỏng độ trễ press khi trong vùng cuộn, không thì chạm để cuộn là thẻ nhún |
| 4.4 | `Me.kt:534` `BoxWithConstraints` trong mỗi ô tủ truyện | VỪA | `fillMaxWidth().aspectRatio(1/1.45f)`; `Cover` thêm overload theo modifier |
| 4.5 | `contentType` cho danh sách **trộn loại**: ScrollChapter, Notes:174, Glossary:134, Queue:55, Me:99, Cultivation:343 (+key) | THẤP | Danh sách một loại (Detail chương, TocSheet, Search, Offline) không cần |
| 4.6 | `Glossary.kt:85` `mutableStateListOf` chọn nhiều | THẤP | `mutableStateSetOf` |
| 4.7 | Lặt vặt: `Cultivation.kt:286` túi đồ `remember(inv.res, s)`, `Edit.kt:56-59` regex `remember`, `ReaderScroll.kt:219` CompositionLocal ra ngoài item, `Detail.kt:287` onPlaced, `Monitor.kt:371` `liveKey()` ra vòng lấy mẫu | THẤP | |
| 4.8 | Admin (`AdminCrawl:124`, `AdminLlm:64-105`, `AdminReading:28` thiếu key) | THẤP, chỉ chủ app dùng | `remember` + key; làm sau cùng hoặc bỏ |

## Đợt 5 — Build

| # | Việc | Ghi chú |
|---|---|---|
| 5.1 | AGP 9.1 → 9.3+, bật `android.builtInKotlin`, `android.newDsl` theo skill `agp-9-upgrade` | Mở khoá: DSL `optimization {}`, task `analyzeReleaseR8Config`, và thử lại plugin `androidx.baselineprofile` (đang tắt vì vỡ với 9.1 + kotlin.android rời) → sinh profile từ bản release thật |
| 5.2 | Chạy `r8-analyzer` sau 5.1 | Chỉ 1 luật keep (`com.k2fsa.sherpa.onnx.** { *; }`, cần cho JNI — có thể thu hẹp nhưng phải thử giọng offline trên máy) |
| 5.3 | Sinh lại `baseline-prof.txt` sau Đợt 1–4 (+ Reader nếu 0.2 chốt) | Bản hiện tại từ 15/11 |

## Lỗi đúng/sai phát hiện kèm (không phải hiệu năng)

- `ReaderScroll.kt:224` `pointerInput(p)` chỉ khoá theo `p` → giữ `saved`/`st`/`onEdit` cũ: lưu ghi chú xong chạm đoạn đó không mở menu tới khi đoạn rời màn. Sửa: thêm `saved` (và `onEdit`) vào key. Nên sửa cùng 1.5.

## Đã soát, không cần làm

Edge-to-edge đã bật (`enableEdgeToEdge`). R8 full mode + shrink resources đã bật. Vòng tự cuộn Reader, dock tab, `CultivationOrb`, HeroStage (sau sửa), Lunar FloatingMoon, Holo, Monitor IO, Widget, OfflineVoice, HanViet, Fonts, Endpoint, ErrorLog `commit()` (chỉ trong crash handler): đều đúng. Tab ẩn trong pager đã bị gỡ khỏi composition. Không có `runBlocking`/`Thread.sleep`/lớp `Application`.

## Thứ tự đề xuất

0 → 1 (1 bản phát hành) → 3.1–3.3 → 2 → 4 → 5. Mỗi đợt: build release, chạy unit test, lái máy ảo qua màn bị sửa, so số đo 0.1.
