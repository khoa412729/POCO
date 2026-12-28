# AI Connector 5.7 — Báo cáo UX/UI

**Ngày:** 28/12/2026 (ICT)  
**Baseline:** 5.7.0-poco / build 142, [56370f3](https://github.com/khoa412729/POCO/commit/56370f3a29846745c2cae1e69f66f29a141b5aab)  
**Trạng thái:** APPROVED / IMPLEMENTED (phạm vi 6.0) — chủ dự án chốt đổi tên POCO Harness và triển khai đề xuất ngày 28/12/2026. Xem [kết quả](#8-kết-quả-triển-khai-60); phần đánh giá dưới đây là ảnh chụp lịch sử 5.7.

## 1. Đánh giá tổng thể

**6,5/10** (đánh giá chuyên gia định tính, không phải kết quả usability test). Giao diện có bản sắc nhưng mô hình thông tin đã tụt hậu so với kiến trúc POCO. Bản 5.3 đã hoàn thành đợt UX/UI trước; báo cáo này ghi nhận khoảng cách phát sinh sau khi bổ sung các capability và native agent.

### Hiện trạng

| Màn hình | Nhận xét | Mức độ bằng chứng |
|---|---|---|
| Trang chủ | Dễ nhận biết trạng thái. Câu “AI vào được máy qua cả bốn đường” không còn phản ánh đúng kiến trúc. Quả cầu chiếm phần lớn vùng nhìn. | Ảnh thực tế do chủ dự án cung cấp, 10:27 ICT; đối chiếu code |
| Tiến trình | Theo dõi công việc, lịch sử và màn hình ẩn. Cần phân biệt đầy đủ nguồn tác vụ native Claude/Codex với Debian. | Rà mã nguồn, chưa kiểm thử màn hình trực tiếp |
| Công cụ | Đã có hàng Codex native và Claude native nhưng nằm chung mục Kết nối; hàng chỉ đọc trạng thái packaged/prepared/login file, chưa có nút đăng nhập/kiểm thử riêng. | Rà mã nguồn, chưa kiểm thử màn hình trực tiếp |
| Cài đặt | Quyền Android rõ ràng; thiếu nơi quản lý trạng thái tài khoản AI và môi trường thực thi. | Rà mã nguồn, chưa kiểm thử màn hình trực tiếp |

Live core build 142 báo 7/7 thành phần ready: remote_access, screen, adb, app_shell, debian, jobs, permissions. Native Codex 0.180.0 và Claude Code 2.1.357 đều packaged/prepared, đã xác thực tài khoản. Claude auth status xác nhận loggedIn=true, lệnh print bị chặn bởi hạn mức tuần (reset 31/12 01:00 ICT); native inference/tool/Remote Control chưa được xác minh. Codex native đã có bằng chứng model/tool từ 5.6, chưa chạy lại turn trên 5.7. PeerBridge enabled/running, Debian ready. Không suy diễn trạng thái của kết nối độc lập từ trạng thái tiến trình.

## 2. Vấn đề ưu tiên

| Ưu tiên | Vấn đề | Hướng xử lý |
|---|---|---|
| P0 | Sai mô hình thông tin: RDC, Trợ năng, ADB, Debian không phải bốn đường tương đương | Phân loại theo kết nối, quyền/capability, môi trường thực thi và agent AI |
| P0 | “Sẵn sàng” chưa đủ chính xác: hạ tầng ready không đồng nghĩa dịch vụ AI có thể suy luận | Tách hạ tầng, trạng thái agent, auth, quota, bằng chứng kiểm thử |
| P1 | Quả cầu chiếm quá nhiều không gian | Thu gọn biểu tượng trạng thái để ưu tiên thông tin thực dụng |
| P1 | Thiếu tính minh bạch về tác vụ: agent, môi trường, nguồn gửi, hành động, trạng thái | Hợp nhất receipt đang có; dừng riêng tác vụ và xem kết quả/lỗi |
| P2 | “Ngắt” gộp các hành động có phạm vi khác nhau | Phân biệt dừng công việc, ngắt kết nối, tắt Debian; trình bày rõ hậu quả |

## 3. Kiến trúc giao diện đề xuất

Giữ bốn tab hiện tại; tách lớp khái niệm, không tăng số lượng “đường” bằng cách cộng các thành phần không tương đương.

### Trang chủ

- Tổng quan sức khỏe hệ thống và việc cần xử lý.
- **Kết nối:** Desktop Commander, PeerBridge, Claude Remote Control, Codex Remote Control; ghi rõ native hay Debian và chỉ hiển thị trạng thái dựa trên bằng chứng thực.
- **Quyền điều khiển:** Trợ năng, ADB, shell, thông báo, tệp.
- **Môi trường thực thi:** Android native, Debian.
- **Agent AI:** Claude native, Codex native, Claude/Codex trong Debian.
- Tác vụ đang chạy và hành động phù hợp nhất với lỗi hoặc việc cần làm.

### Tiến trình

- Danh sách hợp nhất với bộ lọc theo agent, môi trường, trạng thái và nguồn gửi.
- Dừng riêng tác vụ; xem bước, kết quả, thời gian và lỗi.
- Giữ khả năng xem màn hình ẩn; không đếm trùng cùng một tác vụ qua nhiều lớp.

### Công cụ

- Quản lý kết nối, runtime, agent, Terminal, tệp và màn hình ẩn.
- Mỗi agent: phiên bản, trạng thái xác thực, lần kiểm tra gần nhất; hiển thị quota nếu có dữ liệu đáng tin cậy, không suy ra từ sự hiện diện của file đăng nhập.
- Nút đăng nhập, kiểm thử nhỏ và mở phiên với đúng môi trường, dùng cơ chế upstream hiện hành.

### Cài đặt

- Quyền Android, tự khởi động, thông báo, âm thanh, quyền kết nối và thông tin phiên bản.
- Giải thích phạm vi ngắt kết nối và tắt Debian. Giữ khả năng phục hồi và guard của Android.

## 4. Định hướng visual

Giữ xanh ngọc, typography serif, quả cầu khảm trai và nhận diện của 5.3. Thu nhỏ quả cầu thành biểu tượng trạng thái ở đầu trang; sử dụng phần còn lại cho thẻ thông tin dễ đọc. Không biến app thành dashboard kỹ thuật dày đặc.

Nhãn trạng thái: **Sẵn sàng · Đang chạy · Chưa đăng nhập · Hết hạn mức · Chưa kiểm thử · Lỗi**; bổ sung “Đang nối”, “Không khả dụng”/“Chưa biết” khi cần. Không chỉ dùng màu. Lỗi quota là tình trạng dịch vụ/agent, không phải hạ tầng offline. Không gán trạng thái “Sẵn sàng” chỉ dựa vào login_file_present. Không phát sinh polling inference tốn quota để tô trạng thái; dùng lần kiểm tra đã có và hành động kiểm thử do người dùng chủ động.

## 5. Tiêu chí nghiệm thu đề xuất

- [ ] Native Claude/Codex hiển thị đúng khi Debian tắt, kể cả khi một agent còn chưa xác minh model/tool.
- [ ] Mất Wi-Fi/ADB không khiến tất cả thành phần bị báo offline sai.
- [ ] Hết quota không bị báo nhầm lỗi kết nối/chưa đăng nhập; quota unknown được biểu thị trung thực.
- [ ] Không đếm trùng một tác vụ qua nhiều lớp hoặc suy diễn kết quả chưa rõ thành success.
- [ ] Người dùng hiểu phạm vi ngắt và có thể dừng đúng tác vụ mong muốn.
- [ ] Kiểm thử TalkBack, cỡ chữ lớn, vùng chạm và giảm chuyển động; kiểm thử thực tế tương phản và bố cục trên POCO.
- [ ] Kiểm tra trang chủ, Tiến trình, Công cụ, Cài đặt ở trạng thái bình thường, mất ADB, Debian tắt, agent đăng nhập/quota lỗi, nhiều tác vụ và phục hồi.
- [ ] Không sửa runtime ổn định, không thêm orchestration layer hay scheduler mới chỉ vì UI; dùng nguồn trạng thái hiện tại, mở rộng có căn cứ khi cần.

## 6. Kết luận

Đề xuất tái cấu trúc UX/UI ở một mốc tiếp theo (có thể là 6.0 nếu chủ dự án chốt), không chỉ thêm hai icon vào quả cầu. Làm đúng mô hình trạng thái trước, visual design sau. Đây là kết luận ở thời điểm khảo sát 5.7; disposition 6.0 ở mục 8.

## 7. Nguồn đối chiếu

- Ảnh trang chủ 10:27 ICT do chủ dự án cung cấp trong cuộc trò chuyện, không đính kèm dữ liệu riêng tư lên GitHub.
- Trạng thái core và computing trực tiếp 28/12; [handoff build 142](../rebirth.md#current-handoff).
- Mã nguồn baseline: [HomeText.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/home/HomeText.kt), [activity_main.xml](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/res/layout/activity_main.xml), [Readiness.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/service/Readiness.kt), [LiveWork.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/service/LiveWork.kt).
- [JobsPage.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/home/JobsPage.kt), [ToolsPage.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/home/ToolsPage.kt), [SettingsPage.kt](https://github.com/khoa412729/POCO/blob/56370f3a29846745c2cae1e69f66f29a141b5aab/app/src/main/kotlin/com/mobilemcp/pro/home/SettingsPage.kt), [native Claude](../native-claude.md), [native Codex](../native-codex.md).
- Phạm vi: đánh giá visual trang chủ và rà nguồn code các tab; chưa phải end-to-end usability/accessibility audit của cả bốn tab.


## 8. Kết quả triển khai 6.0

[PR #100](https://github.com/khoa412729/POCO/pull/100) merged: POCO Harness 6.0.0-poco/143. Giữ bốn tab và nhận diện; thu gọn quả cầu, tách kết nối/quyền/môi trường/agent, hiển thị trạng thái auth do CLI xác nhận khi chủ động kiểm tra; quota/model chưa biết vẫn là chưa biết. Tiến trình có lọc môi trường, không suy diễn biến mất thành thành công; Cài đặt ghi rõ phạm vi dừng job, RDC, ngắt toàn bộ. Không thêm runtime/scheduler hay quyền, giữ package ID và signing identity. Đăng nhập/mở phiên bằng hướng dẫn lệnh có sẵn, không phải luồng OAuth riêng trong UI. Không thêm điều khiển tắt Debian riêng; chưa thực hiện bộ lọc agent/trạng thái/nguồn gửi đầy đủ. 228/228 JVM, 4/4 launcher; build/sign PASS. Cây mã nguồn build và merge trùng khớp. Các mục nghiệm thu UI thực tế, TalkBack/cỡ chữ, mất kết nối và agent quota không được đánh dấu PASS chỉ từ unit test. Handoff và điều kiện thực tế ở [Current handoff](../rebirth.md#current-handoff). Theo quyết định chủ dự án, chuyển vận hành/bảo trì theo nhu cầu, không tự mở lại roadmap phát triển.


### Nghiệm thu trên máy sau cài (28/12/2026 ICT)

- Bản cài 6.0.0-poco/143, SHA-256 base APK trùng bản ký; tất cả 7 readiness parts ready sau khi kết thúc, không còn session thử nghiệm hoặc active job. Trực tiếp trên màn hình ẩn 1268×2756/520, không chiếm màn hình chính; xem ảnh và thao tác bốn tab.
- Trang chủ hiển thị tác vụ thật, đủ bốn nhóm, cuộn qua được; nhận diện và chữ rõ. Khi bận, thẻ tác vụ cao làm môi trường/AI agent nằm dưới nếp cuộn. Công cụ: từng nút kiểm tra native CLI trả thành công và cập nhật thời điểm, Codex guidance sheet mở được; quota/inference vẫn chưa kiểm tra. Cài đặt hiển thị 6.0, các quyền, phạm vi ngắt; AI Connector là tên thư mục chung hiện hữu đã được cấp quyền, không phải nhãn app còn sót.
- Tiến trình: lọc Debian loại tác vụ ADB; job vô hại 1228-091528-387b xem đúng output rồi dừng riêng bằng UI, báo đã dừng, Debian state stopped/TERM; job 1228-091646-57f9 hoàn thành exit 0, lịch sử Xong và chi tiết đầu ra POCO_UI_OUTPUT_OK khớp runtime. Danh sách cập nhật động khiến hai lần semantic tap stale, phải đọc lại hoặc dùng chain; không đánh đồng độ trễ remote với app bị chậm.
- Không thử TalkBack/cỡ chữ lớn, giảm chuyển động, mất ADB/tắt Debian/ngắt toàn bộ, hoặc model inference (Claude vẫn có evidence quota tuần trước reset 31/12). Không coi các mục đó PASS. Scope hiện tại đủ vận hành; hạn chế UX còn lại ghi nhận, không mở vòng phát triển mới.
