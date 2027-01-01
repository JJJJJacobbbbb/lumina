package com.genui.learn.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentAttachmentTest {

    private fun buildTextPdf(body: String): ByteArray {
        val contentStream = buildString {
            append("BT\n")
            append("72 720 Td\n")
            append("(")
            append(body)
            append(") Tj\n")
            append("ET\n")
        }
        val pdf = buildString {
            append("%PDF-1.4\n")
            append("4 0 obj\n<< /Length ")
            append(contentStream.length)
            append(" >>\nstream\n")
            append(contentStream)
            append("endstream\nendobj\n")
            append("%%EOF\n")
        }
        return pdf.toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun detectsPdfHeaderEvenWithoutMimeType() {
        assertTrue(PdfTextExtractor.isPdf(buildTextPdf("hello")))
        assertFalse(PdfTextExtractor.isPdf("plain text payload".toByteArray()))
        assertFalse(PdfTextExtractor.isPdf(ByteArray(0)))
    }

    @Test
    fun extractsTextFromUncompressedContentStream() {
        val body = "Signal and system chapter one introduces the convolution integral"
        val extracted = PdfTextExtractor.extract(buildTextPdf(body))
        assertNotNull(extracted)
        assertTrue(extracted!!.contains("convolution integral"))
    }

    @Test
    fun returnsNullForPdfWithoutReadableTextOperators() {
        val scanned = buildString {
            append("%PDF-1.4\n")
            append("1 0 obj\n<< /Type /XObject /Subtype /Image >>\n")
            append("stream\n")
            append("\u0000\u0001\u0002binarypayload\u0000")
            append("\nendstream\nendobj\n%%EOF\n")
        }.toByteArray(Charsets.ISO_8859_1)
        assertNull(PdfTextExtractor.extract(scanned))
    }

    @Test
    fun splitsStoredFileBlockIntoNameAndQuestion() {
        val fence = fileFenceFor("print(1)")
        val raw = FILE_HEADER_PREFIX + "demo.py]\n" + fence + "\n" + "print(1)" + "\n" + fence + "\n\n" + "what does this code do"
        val parsed = splitUserFileBlocks(raw)
        assertEquals(listOf("demo.py"), parsed.fileNames)
        assertEquals("what does this code do", parsed.text)
    }

    @Test
    fun choosesFenceLongerThanBackticksInsideBody() {
        val ticks = "\u0060\u0060\u0060"
        val body = "line one\n" + ticks + "\nline three"
        val fence = fileFenceFor(body)
        assertEquals(4, fence.length)
        val raw = FILE_HEADER_PREFIX + "notes.md]\n" + fence + "\n" + body + "\n" + fence + "\n\n" + "summarize"
        val parsed = splitUserFileBlocks(raw)
        assertEquals(listOf("notes.md"), parsed.fileNames)
        assertEquals("summarize", parsed.text)
    }

    @Test
    fun leavesPlainUserMessageUntouched() {
        val parsed = splitUserFileBlocks("   explain the fourier transform  ")
        assertTrue(parsed.fileNames.isEmpty())
        assertEquals("explain the fourier transform", parsed.text)
    }

    private fun buildCidPdf(codes: String, cmapEntries: List<Pair<String, String>>): ByteArray {
        val cmap = buildString {
            append("/CIDInit /ProcSet findresource begin\n")
            append("begincmap\n")
            append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
            append("1 beginbfchar\n")
            cmapEntries.forEach { (code, text) ->
                append("<").append(code).append("> <").append(text).append(">\n")
            }
            append("endbfchar\nendcmap\n")
        }
        val content = "BT\n/F1 12 Tf\n72 720 Td\n<" + codes + "> Tj\nET\n"
        val pdf = buildString {
            append("%PDF-1.5\n")
            append("5 0 obj\n<< /Length ").append(cmap.length).append(" >>\nstream\n")
            append(cmap)
            append("endstream\nendobj\n")
            append("6 0 obj\n<< /Length ").append(content.length).append(" >>\nstream\n")
            append(content)
            append("endstream\nendobj\n")
            append("%%EOF\n")
        }
        return pdf.toByteArray(Charsets.ISO_8859_1)
    }

    @Test
    fun decodesCjkTextThroughToUnicodeCMap() {
        val pdf = buildCidPdf(
            codes = "000100020003",
            cmapEntries = listOf("0001" to "795E", "0002" to "7ECF", "0003" to "7F51"),
        )
        val extracted = PdfTextExtractor.extract(pdf)
        assertNotNull(extracted)
        assertEquals("神经网", extracted)
    }
}
