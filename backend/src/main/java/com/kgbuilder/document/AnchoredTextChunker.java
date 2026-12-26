package com.kgbuilder.document;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 带页/行定位锚点的结构化切块器。
 * 优先按 Markdown 章节标题与自然段落边界切分，精确保留 chunkIndex / pageStart / pageEnd / lineStart / lineEnd。
 */
@Component
public class AnchoredTextChunker {

    public List<AnchoredChunk> chunk(DocumentParser.ParsedDocument parsed, int targetChars, int overlapChars) {
        int maxLen = Math.max(300, targetChars);
        int overlap = Math.max(0, Math.min(overlapChars, maxLen / 3));

        List<AnchoredLine> allLines = new ArrayList<>();
        int globalLineNo = 0;
        for (DocumentParser.PageContent page : parsed.pages()) {
            String[] lines = page.text().split("\n", -1);
            for (String line : lines) {
                globalLineNo++;
                allLines.add(new AnchoredLine(page.pageNo(), globalLineNo, line));
            }
        }
        if (allLines.isEmpty()) {
            return List.of();
        }

        List<AnchoredChunk> chunks = new ArrayList<>();
        int idx = 0;
        int n = allLines.size();
        int chunkIndex = 0;

        while (idx < n) {
            StringBuilder buf = new StringBuilder();
            int startIdx = idx;
            int endIdx = idx;

            while (endIdx < n) {
                AnchoredLine al = allLines.get(endIdx);
                String text = al.text();
                boolean isHeading = text.startsWith("## ") || text.startsWith("### ");

                // 遇到新二级/三级标题且当前块已有一定长度时主动切块，保持语义边界完整
                if (isHeading && buf.length() >= maxLen / 2 && endIdx > startIdx) {
                    break;
                }
                if (buf.length() + text.length() + 1 > maxLen && buf.length() > 0) {
                    break;
                }
                if (!buf.isEmpty()) {
                    buf.append('\n');
                }
                buf.append(text);
                endIdx++;
            }

            // 防止单行超长死循环
            if (endIdx == startIdx) {
                buf.append(allLines.get(endIdx).text());
                endIdx++;
            }

            String content = buf.toString().trim();
            if (!content.isEmpty()) {
                AnchoredLine first = allLines.get(startIdx);
                AnchoredLine last = allLines.get(endIdx - 1);
                chunks.add(new AnchoredChunk(
                        chunkIndex++,
                        first.pageNo(),
                        last.pageNo(),
                        first.lineNo(),
                        last.lineNo(),
                        content
                ));
            }

            if (endIdx >= n) {
                break;
            }

            // 计算行级 overlap
            int nextIdx = endIdx;
            if (overlap > 0) {
                int backChars = 0;
                int probe = endIdx - 1;
                while (probe > startIdx && backChars < overlap) {
                    backChars += allLines.get(probe).text().length() + 1;
                    probe--;
                }
                nextIdx = Math.max(startIdx + 1, probe + 1);
            }
            idx = nextIdx;
        }
        return chunks;
    }

    private record AnchoredLine(int pageNo, int lineNo, String text) {}

    public record AnchoredChunk(
            int chunkIndex,
            int pageStart,
            int pageEnd,
            int lineStart,
            int lineEnd,
            String content
    ) {}
}
