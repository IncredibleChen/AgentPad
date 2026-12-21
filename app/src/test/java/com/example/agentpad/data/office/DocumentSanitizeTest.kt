package com.example.agentpad.data.office

import com.example.agentpad.data.FileKind
import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentSanitizeTest {

    @Test
    fun sanitizeDocNameBlocksTraversalAndBuildsSafeOfficeNames() {
        assertEquals("evil.docx", sanitizeDocName("../../evil.docx", FileKind.DOCX))
        assertEquals("evil.xlsx", sanitizeDocName("..\\..\\evil.xlsx", FileKind.XLSX))
        assertEquals("a b c.pptx", sanitizeDocName("a:b*c?.pptx", FileKind.PPTX))
        assertEquals("年终 报告.docx", sanitizeDocName("  年终   报告  ", FileKind.DOCX))
        assertEquals("新建文档.docx", sanitizeDocName("...", FileKind.DOCX))
        assertEquals("report.docx", sanitizeDocName("sub/dir/report", FileKind.DOCX))
        assertEquals("新建工作簿.xlsx", sanitizeDocName("/", FileKind.XLSX))
    }
}
