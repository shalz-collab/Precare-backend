package com.precare.reports;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;

/**
 * Pulls plain text out of uploaded reports.
 * <ul>
 *   <li>.txt / .md: read directly</li>
 *   <li>.docx: paragraphs from word/document.xml</li>
 *   <li>.pdf: embedded text via PDFBox; scanned PDFs are rendered and OCR'd</li>
 *   <li>images: OCR with the {@code tesseract} CLI (installed in the Docker image)</li>
 * </ul>
 * Replaces the original backend's macOS-only Vision OCR, so it runs on any Linux server.
 */
@Service
public class TextExtractionService {

    private static final Logger log = LoggerFactory.getLogger(TextExtractionService.class);

    public static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".png", ".jpg", ".jpeg", ".tif", ".tiff", ".bmp", ".webp", ".txt", ".md", ".pdf", ".docx");
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(".png", ".jpg", ".jpeg", ".tif", ".tiff", ".bmp", ".webp");
    private static final Pattern DOCX_PARAGRAPH = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL);
    private static final Pattern DOCX_TEXT = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>");
    private static final int MAX_OCR_PDF_PAGES = 10;

    private final PreCareProperties.Ocr ocr;

    public TextExtractionService(PreCareProperties props) {
        this.ocr = props.ocr();
    }

    public String extract(Path file, String extension) {
        String ext = extension.toLowerCase(Locale.ROOT);
        String text;
        try {
            text = switch (ext) {
                case ".txt", ".md" -> Files.readString(file, StandardCharsets.UTF_8).strip();
                case ".docx" -> extractDocx(file);
                case ".pdf" -> extractPdf(file);
                default -> IMAGE_EXTENSIONS.contains(ext) ? ocrImage(file) : "";
            };
        } catch (IOException e) {
            log.warn("Text extraction failed for {}: {}", ext, e.getMessage());
            text = "";
        }
        if (text == null || text.isBlank()) {
            throw ApiException.badRequest("No readable text found. Please upload a clear photo, PDF, or Word document "
                    + "of your pregnancy medical report.");
        }
        return text.strip();
    }

    private String extractDocx(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry("word/document.xml");
            if (entry == null) {
                return "";
            }
            String xml;
            try (InputStream in = zip.getInputStream(entry)) {
                xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            List<String> lines = new ArrayList<>();
            Matcher para = DOCX_PARAGRAPH.matcher(xml);
            while (para.find()) {
                StringBuilder sb = new StringBuilder();
                Matcher t = DOCX_TEXT.matcher(para.group());
                while (t.find()) {
                    sb.append(unescapeXml(t.group(1)));
                }
                String line = sb.toString().strip();
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
            return String.join("\n", lines);
        } catch (java.util.zip.ZipException e) {
            throw ApiException.badRequest("The Word document could not be read. Please upload a .docx or PDF file.");
        }
    }

    private String extractPdf(Path file) throws IOException {
        try (PDDocument doc = Loader.loadPDF(file.toFile())) {
            String text = new PDFTextStripper().getText(doc);
            if (text != null && !text.isBlank()) {
                return text;
            }
            // Scanned PDF: render pages and OCR them.
            PDFRenderer renderer = new PDFRenderer(doc);
            StringBuilder sb = new StringBuilder();
            int pages = Math.min(doc.getNumberOfPages(), MAX_OCR_PDF_PAGES);
            for (int i = 0; i < pages; i++) {
                BufferedImage img = renderer.renderImageWithDPI(i, 300, ImageType.GRAY);
                Path tmp = Files.createTempFile("precare-page-", ".png");
                try {
                    ImageIO.write(img, "png", tmp.toFile());
                    sb.append(ocrImage(tmp)).append('\n');
                } finally {
                    Files.deleteIfExists(tmp);
                }
            }
            return sb.toString();
        }
    }

    private String ocrImage(Path image) throws IOException {
        String cmd = ocr.tesseractCommand();
        if (cmd == null || cmd.isBlank()) {
            throw ApiException.badRequest("Image OCR is not enabled on this server. Please upload a PDF or Word document.");
        }
        Process proc;
        try {
            proc = new ProcessBuilder(cmd, image.toAbsolutePath().toString(), "stdout")
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException e) {
            log.warn("tesseract is not available ({}); image OCR disabled", e.getMessage());
            throw ApiException.badRequest("Image OCR is not available on this server. Please upload a PDF or Word document.");
        }
        try {
            byte[] out = proc.getInputStream().readAllBytes();
            if (!proc.waitFor(ocr.timeout().toSeconds(), TimeUnit.SECONDS)) {
                proc.destroyForcibly();
                return "";
            }
            return proc.exitValue() == 0 ? new String(out, StandardCharsets.UTF_8) : "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
            return "";
        }
    }

    private static String unescapeXml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }
}
