# Bài 1 - ETL Markdown vào Supabase pgvector

## Thành phần đã triển khai

- `DocumentIngestionService` đọc một Spring `Resource` bằng `MarkdownDocumentReader`.
- Metadata `category` lấy từ tham số của mỗi lần gọi; `source_file` lấy từ tên của `Resource`.
- `TokenTextSplitter` dùng `chunkSize = 600`, `minChunkSizeChars = 120` và giới hạn 10.000 chunk.
- Chỉ gọi `VectorStore.add(...)` sau khi đọc và chia tài liệu thành công.
- File không tồn tại, không đọc được, sai đuôi `.md`/`.markdown`, rỗng hoặc không tạo được chunk đều được log và ném lại dưới dạng runtime exception để transaction rollback.

> Spring AI 2.0.0 đặt tên giới hạn 10.000 là `maxNumChunks`, không phải `maxTokens`. Vì vậy mã nguồn dùng `.withMaxNumChunks(10_000)` để ánh xạ đúng yêu cầu vào API thực tế.

## Vì sao để `maximum-pool-size: 4`

`maximum-pool-size` là số connection tối đa mà **một instance** ứng dụng giữ trong HikariCP. Con số 4 không phải giới hạn bắt buộc của Supabase; đây là mức phân bổ bảo thủ và phù hợp cho ETL nhỏ trên Free Tier:

1. Free/Nano có tài nguyên CPU và RAM thấp hơn các compute tier trả phí. Connection PostgreSQL có chi phí bộ nhớ và scheduling ngay cả khi phần lớn thời gian nhàn rỗi.
2. Connection budget còn được dùng bởi Dashboard, Auth, PostgREST, Realtime, SQL editor và các ứng dụng khác. Nhiều instance Spring Boot sẽ nhân pool lên: 3 instance với pool 10 có thể tạo tối đa 30 client connection; pool 4 chỉ tạo tối đa 12.
3. Pipeline này chủ yếu chờ embedding local từ Ollama rồi ghi theo batch, nên thường không cần 10 connection mặc định của Hikari. Pool lớn hơn không làm embedding nhanh hơn nhưng làm tăng nguy cơ connection spike và lỗi timeout/too-many-connections.
4. URL đề bài dùng cổng `6543`, tức Supavisor transaction mode. `prepareThreshold=0` được thêm vào JDBC URL vì transaction mode không hỗ trợ prepared statement phía server.

Tài liệu hiện hành của Supabase ghi Free/Nano có 60 direct connection và 200 pooler client connection, nhưng đây vẫn là tài nguyên dùng chung chứ không phải quota nên cấp hết cho một Hikari pool. Cần theo dõi Database Connections trong Dashboard và tăng/giảm pool theo tải đo được.

Nguồn: [Supabase - Connect to Postgres](https://supabase.com/docs/guides/database/connecting-to-postgres), [Supabase - Max database connections](https://supabase.com/docs/guides/troubleshooting/how-to-change-max-database-connections-_BQ8P5).

## Tác động của `minChunkSizeChars = 120` đến RAG

Trong `TokenTextSplitter`, đây **không phải** ngưỡng loại bỏ mọi chunk ngắn hơn 120 ký tự. Khi văn bản còn dài hơn `chunkSize`, splitter lấy cửa sổ khoảng 600 token, tìm dấu câu cuối cùng (`.`, `?`, `!`, xuống dòng) và chỉ cắt tại đó nếu vị trí dấu câu nằm sau ký tự thứ 120. Việc loại bỏ chunk quá ngắn do tham số khác là `minChunkLengthToEmbed`.

- Nếu đặt quá thấp, splitter có thể cắt tại một dấu câu rất sớm, tạo nhiều chunk ngắn, thiếu ngữ cảnh, tăng số embedding và dễ trả về các đoạn đúng từ khóa nhưng không đủ ý để LLM trả lời.
- Nếu đặt quá cao, nhiều ranh giới câu/đoạn tự nhiên bị bỏ qua; chunk dễ chứa nhiều chủ đề, làm vector biểu diễn ý nghĩa bị pha loãng và giảm precision khi retrieval.
- Giá trị 120 là điểm cân bằng: tránh mảnh văn bản vụn nhưng vẫn ưu tiên kết thúc ở biên câu. Cần đánh giá lại bằng tập câu hỏi thật; tài liệu quy trình nhiều mục ngắn có thể phù hợp với giá trị thấp hơn, còn chính sách cần nhiều ngữ cảnh có thể cần giá trị cao hơn hoặc thêm overlap.

Nguồn: [Spring AI - ETL Pipeline/TokenTextSplitter](https://docs.spring.io/spring-ai/reference/api/etl-pipeline.html).

## Log chạy kiểm thử

Lệnh:

```powershell
.\gradlew.bat test --tests "com.example.ss08hw01.service.DocumentIngestionServiceTest.ingestsMarkdownWithDynamicMetadata" --rerun-tasks --info
```

Log thu được ngày 23/08/2026:

```text
23:10:26.661 [Test worker] INFO  DocumentIngestionService -- Bắt đầu nạp tài liệu: source_file=quy-trinh-doi-tra.md, category=doi-tra
23:10:26.933 [Test worker] INFO  DocumentIngestionService -- Nạp tài liệu thành công: source_file=quy-trinh-doi-tra.md, category=doi-tra, documents=4, chunks=4
BUILD SUCCESSFUL in 13s
```

Log trên là lần chạy thật của reader, splitter và luồng gọi `VectorStore.add`; test dùng mock `VectorStore` để không ghi dữ liệu ngoài ý muốn. Muốn có minh chứng ghi thật vào Supabase, cần cung cấp `SUPABASE_DB_URL`, `SUPABASE_DB_USERNAME`, `SUPABASE_DB_PASSWORD`, chạy Ollama cùng model `nomic-embed-text`, rồi gọi `ingest(...)` trong application context.

## Lưu ý cấu hình Spring AI 2.0.0

Hai key trong cấu hình cũ đã được cập nhật theo API 2.0.0:

- `spring.ai.vectorstore.pgvector.dimension` thành `dimensions`.
- `spring.ai.ollama.embedding.options.model` thành `spring.ai.ollama.embedding.model`.

`nomic-embed-text` tạo vector 768 chiều, nên bảng `vector_store` hiện có chiều khác phải được migrate/re-create trước khi nạp.
