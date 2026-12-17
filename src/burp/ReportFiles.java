package burp;

import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import java.awt.Color;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;

import javax.imageio.ImageIO;

final class ReportFiles {
    private static PDFont font(PDDocument pdf) throws IOException {
        for (String name :
                new String[] {
                    System.getenv("WINDIR") + "/Fonts/arial.ttf",
                    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
                    "/System/Library/Fonts/Supplemental/Arial.ttf"
                }) {
            Path file = Path.of(name);
            if (Files.isRegularFile(file)) return PDType0Font.load(pdf, file.toFile());
        }
        return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    }

    private static final class Pages implements AutoCloseable {
        final PDDocument pdf;
        final PDFont font;
        float y;
        PDPageContentStream stream;

        Pages(PDDocument pdf) throws IOException {
            this.pdf = pdf;
            font = font(pdf);
        }

        void room(float height) throws IOException {
            if (stream != null && y - height >= 46) return;
            close();
            PDPage page = new PDPage(PDRectangle.A4);
            pdf.addPage(page);
            stream = new PDPageContentStream(pdf, page);
            y = 793;
            line("LOGIC MAPPER     /     " + pdf.getNumberOfPages(), 9, new Color(4, 109, 107));
            y -= 12;
        }

        void line(String text, float size, Color color) throws IOException {
            stream.setNonStrokingColor(color);
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(44, y);
            stream.showText(text);
            stream.endText();
            y -= size + 5;
        }

        void block(Report.Block b) throws IOException {
            if (b.image() != null) {
                PDImageXObject img = PDImageXObject.createFromByteArray(pdf, b.image(), b.label());
                float scale =
                        Math.min(.6f, Math.min(503f / img.getWidth(), 640f / img.getHeight()));
                float height = img.getHeight() * scale;
                room(height + 12);
                y -= height;
                stream.drawImage(img, 44, y, img.getWidth() * scale, height);
                y -= 14;
                return;
            }
            float size =
                    switch (b.type()) {
                        case "h1" -> 20;
                        case "h2" -> 15;
                        default -> 10;
                    };
            boolean title = !b.type().equals("row");
            if (title) {
                room(b.value().equals("Business flow") ? 515 : 70);
                y -= 9;
            }
            Color color = title ? new Color(6, 102, 102) : new Color(27, 49, 70);
            String value = b.value();
            if (!b.label().isBlank()) {
                room(36);
                line(b.label(), 8, new Color(8, 100, 113));
            }
            for (String paragraph : value.split("\\R", -1)) {
                StringBuilder line = new StringBuilder();
                float width = 0;
                for (int i = 0; i < paragraph.length(); ) {
                    int code = paragraph.codePointAt(i);
                    i += Character.charCount(code);
                    String glyph = Character.isISOControl(code) ? " " : Character.toString(code);
                    float w;
                    try {
                        w = font.getStringWidth(glyph) * size / 1000;
                    } catch (IllegalArgumentException ex) {
                        glyph = "?";
                        w = font.getStringWidth(glyph) * size / 1000;
                    }
                    if (width + w > 502) {
                        int split = line.lastIndexOf(" ");
                        if (split <= 0) split = line.length();
                        room(size + 6);
                        line(line.substring(0, split), size, color);
                        line.delete(0, Math.min(split + 1, line.length()));
                        width = font.getStringWidth(line.toString()) * size / 1000;
                    }
                    width += w;
                    line.append(glyph);
                }
                room(size + 6);
                line(line.toString(), size, color);
            }
            y -= 4;
        }

        public void close() throws IOException {
            if (stream != null) {
                stream.close();
                stream = null;
            }
        }
    }

    static byte[] pdf(Report.Document doc) throws IOException {
        try (PDDocument file = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            try (Pages pages = new Pages(file)) {
                for (var b : doc.blocks()) pages.block(b);
            }
            file.save(out);
            return out.toByteArray();
        }
    }

    static void entry(ZipOutputStream zip, String path, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(data);
        zip.closeEntry();
    }

    static void entry(ZipOutputStream zip, String path, String xml) throws IOException {
        entry(zip, path, xml.getBytes(StandardCharsets.UTF_8));
    }

    static String xml(String value) {
        return Report.escape(
                        value.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]", ""))
                .replace("\n", "</w:t><w:br/><w:t xml:space=\"preserve\">");
    }

    static byte[] docx(Report.Document doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            String pkg = "http://schemas.openxmlformats.org/package/2006/",
                    office = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
            entry(
                    zip,
                    "[Content_Types].xml",
                    "<Types xmlns=\""
                            + pkg
                            + "content-types\"><Default Extension=\"rels\""
                            + " ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default"
                            + " Extension=\"xml\" ContentType=\"application/xml\"/><Default"
                            + " Extension=\"png\" ContentType=\"image/png\"/><Override"
                            + " PartName=\"/word/document.xml\""
                            + " ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>");
            String head = "<Relationships xmlns=\"" + pkg + "relationships\">";
            entry(
                    zip,
                    "_rels/.rels",
                    head
                            + "<Relationship Id=\"r1\" Type=\""
                            + office
                            + "/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            StringBuilder rels = new StringBuilder(head),
                    body =
                            new StringBuilder(
                                    """
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>
""");
            int id = 0;
            for (var block : doc.blocks()) {
                if (block.image() != null) {
                    id++;
                    String path = "media/report" + id + ".png";
                    entry(zip, "word/" + path, block.image());
                    rels.append(
                            "<Relationship Id=\"img"
                                    + id
                                    + "\" Type=\""
                                    + office
                                    + "/image\" Target=\""
                                    + path
                                    + "\"/>");
                    var image = ImageIO.read(new ByteArrayInputStream(block.image()));
                    long x = Math.min(6050000L, 8300L * image.getWidth()),
                            y = x * image.getHeight() / image.getWidth();
                    body.append(
                            """
<w:p><w:r><w:drawing><wp:inline><wp:extent cx="%1$d" cy="%2$d"/><wp:docPr id="%3$d" name="Figure %3$d"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="%3$d" name="Figure %3$d"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="img%3$d"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="%1$d" cy="%2$d"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>
"""
                                    .formatted(x, y, id));
                    continue;
                }
                boolean heading = !block.type().equals("row");
                body.append(
                        "<w:p><w:pPr>"
                                + (heading ? "<w:keepNext/>" : "")
                                + "<w:spacing w:before=\""
                                + (heading ? 240 : 40)
                                + "\" w:after=\"100\"/></w:pPr>");
                if (!block.label().isBlank())
                    body.append(
                            "<w:r><w:rPr><w:b/><w:color w:val=\"35546A\"/></w:rPr><w:t"
                                + " xml:space=\"preserve\">"
                                    + xml(block.label())
                                    + "   </w:t></w:r>");
                body.append(
                        "<w:r><w:rPr>"
                                + (heading ? "<w:b/><w:color w:val=\"076664\"/>" : "")
                                + "<w:sz w:val=\""
                                + (block.type().equals("h1") ? 38 : heading ? 27 : 21)
                                + "\"/></w:rPr><w:t xml:space=\"preserve\">"
                                + xml(block.value())
                                + "</w:t></w:r></w:p>");
            }
            entry(
                    zip,
                    "word/document.xml",
                    body.append(
                                    "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar"
                                        + " w:top=\"1000\" w:right=\"1000\" w:bottom=\"1000\""
                                        + " w:left=\"1000\" w:header=\"450\" w:footer=\"450\""
                                        + " w:gutter=\"0\"/></w:sectPr></w:body></w:document>")
                            .toString());
            entry(zip, "word/_rels/document.xml.rels", rels.append("</Relationships>").toString());
        }
        return out.toByteArray();
    }
}
