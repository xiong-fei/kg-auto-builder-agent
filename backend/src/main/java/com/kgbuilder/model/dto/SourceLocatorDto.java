package com.kgbuilder.model.dto;

public class SourceLocatorDto {

    private Long documentId;
    private String filename;
    private Long chunkId;
    private Integer chunkIndex;
    private Integer pageStart;
    private Integer pageEnd;
    private Integer lineStart;
    private Integer lineEnd;
    private String quote;
    private String snippet;

    public SourceLocatorDto() {}

    public SourceLocatorDto(Long documentId, String filename, Long chunkId, Integer chunkIndex,
                            Integer pageStart, Integer pageEnd, Integer lineStart, Integer lineEnd,
                            String quote, String snippet) {
        this.documentId = documentId;
        this.filename = filename;
        this.chunkId = chunkId;
        this.chunkIndex = chunkIndex;
        this.pageStart = pageStart;
        this.pageEnd = pageEnd;
        this.lineStart = lineStart;
        this.lineEnd = lineEnd;
        this.quote = quote;
        this.snippet = snippet;
    }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public String getFilename() { return filename; }
    public void setFilename(String filename) { this.filename = filename; }
    public Long getChunkId() { return chunkId; }
    public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
    public Integer getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(Integer chunkIndex) { this.chunkIndex = chunkIndex; }
    public Integer getPageStart() { return pageStart; }
    public void setPageStart(Integer pageStart) { this.pageStart = pageStart; }
    public Integer getPageEnd() { return pageEnd; }
    public void setPageEnd(Integer pageEnd) { this.pageEnd = pageEnd; }
    public Integer getLineStart() { return lineStart; }
    public void setLineStart(Integer lineStart) { this.lineStart = lineStart; }
    public Integer getLineEnd() { return lineEnd; }
    public void setLineEnd(Integer lineEnd) { this.lineEnd = lineEnd; }
    public String getQuote() { return quote; }
    public void setQuote(String quote) { this.quote = quote; }
    public String getSnippet() { return snippet; }
    public void setSnippet(String snippet) { this.snippet = snippet; }
}
