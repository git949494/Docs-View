package com.example

import com.example.engine.DocBlock
import com.example.engine.DocumentContentParser
import com.example.engine.SpreadsheetParser
import com.example.model.DocumentCategory
import com.example.model.DocumentFormat
import com.example.model.FormatUtils
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DocumentParserTest {

  @Test
  fun `all required document extensions map to expected categories`() {
    assertEquals(DocumentCategory.PDF, DocumentFormat.fromFileName("report.pdf")?.category)
    assertEquals(DocumentCategory.DOC, DocumentFormat.fromFileName("letter.doc")?.category)
    assertEquals(DocumentCategory.DOC, DocumentFormat.fromFileName("notes.docx")?.category)
    assertEquals(DocumentCategory.DOC, DocumentFormat.fromFileName("memo.odt")?.category)
    assertEquals(DocumentCategory.DOC, DocumentFormat.fromFileName("rich.rtf")?.category)
    assertEquals(DocumentCategory.XLS, DocumentFormat.fromFileName("sheet.xls")?.category)
    assertEquals(DocumentCategory.XLS, DocumentFormat.fromFileName("checklist.xlsx")?.category)
    assertEquals(DocumentCategory.XLS, DocumentFormat.fromFileName("calc.ods")?.category)
    assertEquals(DocumentCategory.PPT, DocumentFormat.fromFileName("deck.ppt")?.category)
    assertEquals(DocumentCategory.PPT, DocumentFormat.fromFileName("slides.pptx")?.category)
    assertEquals(DocumentCategory.PPT, DocumentFormat.fromFileName("impress.odp")?.category)
    assertEquals(DocumentCategory.OFD, DocumentFormat.fromFileName("invoice.ofd")?.category)
    assertEquals(DocumentCategory.TXT, DocumentFormat.fromFileName("readme.txt")?.category)
  }

  @Test
  fun `formatFileSize formats bytes, KB, and MB cleanly`() {
    assertEquals("512 B", FormatUtils.formatFileSize(512))
    assertEquals("7 KB", FormatUtils.formatFileSize(7 * 1024))
    assertEquals("1.5 MB", FormatUtils.formatFileSize((1.5 * 1024 * 1024).toLong()))
  }

  @Test
  fun `SpreadsheetParser parses minimal xlsx archive`() {
    val xlsx =
      buildZip(
        "xl/workbook.xml" to
          """<workbook><sheets><sheet name="Inspection" r:id="rId1"/></sheets></workbook>""",
        "xl/_rels/workbook.xml.rels" to
          """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
        "xl/sharedStrings.xml" to
          """<sst><si><t>Item</t></si><si><t>Status</t></si><si><t>Pass</t></si></sst>""",
        "xl/worksheets/sheet1.xml" to
          """<worksheet><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
            <row r="2"><c r="A2" t="inlineStr"><is><t>Lift Door</t></is></c><c r="B2" t="s"><v>2</v></c></row>
          </sheetData></worksheet>""",
      )

    val parsed = SpreadsheetParser.parse(xlsx, "xlsx")
    assertEquals(1, parsed.sheets.size)
    val sheet = parsed.sheets.first()
    assertEquals("Inspection", sheet.name)
    assertEquals("Item", sheet.rows[0][0])
    assertEquals("Status", sheet.rows[0][1])
    assertEquals("Lift Door", sheet.rows[1][0])
    assertEquals("Pass", sheet.rows[1][1])
  }

  @Test
  fun `DocumentContentParser parses docx, pptx, ofd, and rtf`() {
    val docx =
      buildZip(
        "word/document.xml" to
          """<w:document><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Quarterly Report</w:t></w:r></w:p>
            <w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Summary text</w:t></w:r></w:p>
          </w:body></w:document>""",
      )
    val docBlocks = DocumentContentParser.parseWordOrText(docx, "docx")
    assertEquals(2, docBlocks.size)
    val h = docBlocks[0] as DocBlock.Paragraph
    assertEquals(1, h.headingLevel)
    assertEquals("Quarterly Report", h.spans.first().text)
    val p = docBlocks[1] as DocBlock.Paragraph
    assertTrue(p.spans.first().bold)

    val pptx =
      buildZip(
        "ppt/slides/slide1.xml" to
          """<p:sld><p:cSld><p:spTree>
            <p:sp><p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>Roadmap</a:t></a:r></a:p></p:txBody></p:sp>
            <p:sp><p:txBody><a:p><a:r><a:t>Milestone 1</a:t></a:r></a:p></p:txBody></p:sp>
          </p:spTree></p:cSld></p:sld>""",
      )
    val slides = DocumentContentParser.parsePresentation(pptx, "pptx")
    assertEquals(1, slides.size)
    assertEquals("Roadmap", slides[0].title)
    assertEquals(listOf("Milestone 1"), slides[0].bodyLines)

    val ofd =
      buildZip(
        "OFD.xml" to """<ofd:OFD><ofd:DocBody><ofd:DocRoot>Doc_0/Document.xml</ofd:DocRoot></ofd:DocBody></ofd:OFD>""",
        "Doc_0/Document.xml" to
          """<ofd:Document><ofd:CommonData><ofd:PageArea><ofd:PhysicalBox>0 0 210 297</ofd:PhysicalBox></ofd:PageArea></ofd:CommonData><ofd:Pages><ofd:Page ID="1" BaseLoc="Pages/Page_0/Content.xml"/></ofd:Pages></ofd:Document>""",
        "Doc_0/Pages/Page_0/Content.xml" to
          """<ofd:Page><ofd:Content><ofd:Layer><ofd:TextObject Boundary="20 30 100 10" Size="4.2"><ofd:TextCode X="0" Y="4">Invoice #101</ofd:TextCode></ofd:TextObject></ofd:Layer></ofd:Content></ofd:Page>""",
      )
    val ofdPages = DocumentContentParser.parseOfd(ofd)
    assertEquals(1, ofdPages.size)
    assertEquals("Invoice #101", ofdPages[0].texts.first().text)

    val rtf = """{\rtf1\ansi {\b Bold Line}\par Plain Line}""".toByteArray()
    val rtfBlocks = DocumentContentParser.parseWordOrText(rtf, "rtf")
    assertTrue(rtfBlocks.size >= 2)
  }

  private fun buildZip(vararg files: Pair<String, String>): ByteArray {
    val bos = ByteArrayOutputStream()
    ZipOutputStream(bos).use { zos ->
      for ((path, content) in files) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
      }
    }
    return bos.toByteArray()
  }
}
