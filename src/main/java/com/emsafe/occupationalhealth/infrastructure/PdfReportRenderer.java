package com.emsafe.occupationalhealth.infrastructure;

import com.emsafe.occupationalhealth.domain.model.ComplianceReport;
import com.emsafe.occupationalhealth.domain.model.DoseSnapshot;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexFinding;
import com.emsafe.occupationalhealth.domain.model.ReportAiAnnex.AnnexRecommendation;
import com.emsafe.occupationalhealth.domain.model.ReportEntry;
import com.emsafe.occupationalhealth.domain.model.ReportEntrySource;
import com.emsafe.occupationalhealth.domain.model.ReportPeriod;
import com.emsafe.occupationalhealth.domain.model.ReportScope;
import com.emsafe.occupationalhealth.domain.model.ZoneAggregate;
import com.emsafe.occupationalhealth.domain.services.ReportNamesPort;
import com.emsafe.occupationalhealth.domain.services.ReportRenderer;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Produce el PDF del reporte de cumplimiento con OpenPDF
 * (informe §5.6.4, PdfReportRenderer).
 *
 * <p>Estructura: encabezado con barra de color y pie "Página X de Y" en todas las páginas;
 * datos del reporte; tarjetas de resumen; la tabla de jornadas (o de zonas); notas de
 * trazabilidad; evidencia (digest de las cifras oficiales) y, en página aparte, el anexo
 * consultivo de IA con su propia huella.</p>
 *
 * <p>El PDF incluye el digest y, por cada cifra, sus referencias de origen: es lo que hace que
 * el documento entregado se pueda contrastar sin volver al sistema (QAS-07). Un reporte por zona
 * se dibuja con otra tabla, sin ninguna columna que pueda identificar a un operario.</p>
 *
 * <p>Fuente: DejaVu Sans embebida (licencia libre, {@code resources/fonts/dejavu/LICENSE.txt}), para
 * que tildes, "µ", "≥" y lo que escriba la IA se dibujen igual en cualquier visor. Un carácter que la
 * fuente no tiene (un emoji, por ejemplo) se sustituye por «�» en vez de desaparecer.</p>
 *
 * <p>Las fechas se muestran en dd/MM/yyyy, hora de Lima. Las jornadas ya vienen fechadas en Lima
 * (ReportEntry.entryDate); la emisión ({@code generatedAt}) está en la hora del servidor y el
 * anexo de IA en UTC: ambas se convierten.</p>
 */
@Component
public class PdfReportRenderer implements ReportRenderer {

    private static final ZoneId LIMA = ReportPeriod.REPORT_ZONE;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    /** Por debajo, verde; desde 80 % y sin llegar al 100 %, ámbar (advertencia); desde 100 %, rojo (excedencia). */
    static final BigDecimal WARNING_PERCENTAGE = new BigDecimal("80");
    static final BigDecimal LIMIT_PERCENTAGE = new BigDecimal("100");

    // ─── Paleta ──────────────────────────────────────────────────────────────
    private static final Color BRAND = new Color(0x0B, 0x4F, 0x6C);
    private static final Color BRAND_SOFT = new Color(0xE6, 0xF0, 0xF4);
    private static final Color ROW_ALT = new Color(0xF5, 0xF7, 0xF9);
    private static final Color BORDER = new Color(0xD5, 0xDB, 0xE1);
    private static final Color TEXT = new Color(0x1F, 0x29, 0x33);
    private static final Color MUTED = new Color(0x61, 0x6E, 0x7C);
    private static final Color GREEN = new Color(0x1E, 0x7B, 0x3A);
    private static final Color GREEN_SOFT = new Color(0xE3, 0xF4, 0xE8);
    private static final Color AMBER = new Color(0x9A, 0x5B, 0x00);
    private static final Color AMBER_SOFT = new Color(0xFF, 0xF1, 0xD6);
    private static final Color RED = new Color(0xB4, 0x23, 0x18);
    private static final Color RED_SOFT = new Color(0xFC, 0xE4, 0xE2);
    private static final Color BLUE = new Color(0x1D, 0x5B, 0xA8);
    private static final Color BLUE_SOFT = new Color(0xE3, 0xEE, 0xFB);
    private static final Color AI = new Color(0x5B, 0x3F, 0xA8);
    private static final Color AI_SOFT = new Color(0xEF, 0xEA, 0xFA);

    // ─── Tipografía ──────────────────────────────────────────────────────────
    private static final Font TITLE = font(16, Font.BOLD, TEXT);
    private static final Font H2 = font(12, Font.BOLD, BRAND);
    private static final Font H3 = font(10, Font.BOLD, TEXT);
    private static final Font BODY = font(9, Font.NORMAL, TEXT);
    private static final Font BODY_BOLD = font(9, Font.BOLD, TEXT);
    private static final Font SMALL = font(8, Font.NORMAL, MUTED);
    private static final Font LABEL = font(8, Font.BOLD, MUTED);
    private static final Font TABLE_HEAD = font(8.5f, Font.BOLD, Color.WHITE);
    private static final Font MONO = new Font(Font.COURIER, 8, Font.NORMAL, TEXT);

    /** Lo que se dibuja en lugar de un carácter que la fuente no tiene. */
    static final String MISSING_GLYPH = "\uFFFD";

    /** DejaVu Sans, cargada una vez desde el classpath y embebida (subconjunto) en cada PDF. */
    static final class Fonts {
        static final BaseFont REGULAR = load("DejaVuSans.ttf");
        static final BaseFont BOLD = load("DejaVuSans-Bold.ttf");
        static final BaseFont ITALIC = load("DejaVuSans-Oblique.ttf");

        private Fonts() {
        }

        private static BaseFont load(String file) {
            try (InputStream in = PdfReportRenderer.class.getResourceAsStream("/fonts/dejavu/" + file)) {
                if (in == null) {
                    throw new IllegalStateException("Missing PDF font /fonts/dejavu/" + file);
                }
                return BaseFont.createFont(file, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true,
                        in.readAllBytes(), null);
            } catch (IOException | DocumentException e) {
                throw new IllegalStateException("Could not load the PDF font " + file, e);
            }
        }

        static BaseFont of(int style) {
            if ((style & Font.BOLD) != 0) return BOLD;
            if ((style & Font.ITALIC) != 0) return ITALIC;
            return REGULAR;
        }
    }

    private final ReportNamesPort names;

    public PdfReportRenderer(ReportNamesPort names) {
        this.names = names;
    }

    @Override
    public byte[] render(ComplianceReport report, ReportAiAnnex aiAnnex) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Margen superior amplio: ahí va la barra del encabezado.
        Document document = new Document(PageSize.A4, 40, 40, 92, 56);
        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new HeaderFooter(report, issuedAt(report)));
            document.addTitle("Reporte de cumplimiento N.º " + report.getId() + " v" + report.getVersion());
            document.addCreator("EMSafe");
            document.open();

            writeMeta(document, report);
            if (report.getScope() == ReportScope.WORKER) {
                writeWorkerSummary(document, report);
                writeWorkerEntries(document, report);
                writeTraceNotes(document, report);
            } else {
                writeZoneSummary(document, report);
                writeZoneEntries(document, report);
            }
            writeEvidence(document, report);
            if (aiAnnex != null) {
                writeAiAnnex(document, report, aiAnnex);
            }
            document.close();
        } catch (DocumentException ex) {
            throw new IllegalStateException(
                    "Could not render report " + report.getId(), ex);
        }
        return out.toByteArray();
    }

    @Override
    public String fileExtension() {
        return "pdf";
    }

    @Override
    public String contentType() {
        return "application/pdf";
    }

    // ─── Encabezado y pie de página ──────────────────────────────────────────

    /**
     * Barra de color con "EMSafe", el título, el número y la versión; pie con la fecha de emisión
     * y "Página X de Y". El total se escribe al cerrar el documento en una plantilla reservada.
     */
    private static final class HeaderFooter extends PdfPageEventHelper {
        private final ComplianceReport report;
        private final String issued;
        private PdfTemplate total;
        private BaseFont base;
        private BaseFont bold;

        HeaderFooter(ComplianceReport report, String issued) {
            this.report = report;
            this.issued = issued;
        }

        @Override
        public void onOpenDocument(PdfWriter writer, Document document) {
            total = writer.getDirectContent().createTemplate(40, 12);
            base = Fonts.REGULAR;
            bold = Fonts.BOLD;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContent();
            Rectangle page = document.getPageSize();
            float left = document.left();
            float right = document.right();

            // Barra superior
            float barHeight = 54;
            float barBottom = page.getHeight() - barHeight;
            cb.saveState();
            cb.setColorFill(BRAND);
            cb.rectangle(0, barBottom, page.getWidth(), barHeight);
            cb.fill();
            cb.setColorFill(new Color(0x2B, 0xB3, 0xC0));
            cb.rectangle(0, barBottom - 3, page.getWidth(), 3);
            cb.fill();
            cb.restoreState();

            text(cb, bold, 18, Color.WHITE, left, barBottom + 21, "EMSafe", Element.ALIGN_LEFT);
            text(cb, base, 8, new Color(0xCF, 0xE6, 0xEE), left, barBottom + 10,
                    "Seguridad ocupacional en campos electromagnéticos", Element.ALIGN_LEFT);
            text(cb, bold, 11, Color.WHITE, right, barBottom + 26,
                    "Reporte de cumplimiento", Element.ALIGN_RIGHT);
            text(cb, base, 9, new Color(0xCF, 0xE6, 0xEE), right, barBottom + 12,
                    "N.º " + report.getId() + "  ·  Versión " + report.getVersion()
                            + "  ·  " + (report.getScope() == ReportScope.WORKER ? "Por trabajador" : "Por zona"),
                    Element.ALIGN_RIGHT);

            // Pie
            float y = document.bottom() - 26;
            cb.saveState();
            cb.setColorStroke(BORDER);
            cb.setLineWidth(0.5f);
            cb.moveTo(left, y + 12);
            cb.lineTo(right, y + 12);
            cb.stroke();
            cb.restoreState();
            text(cb, base, 7.5f, MUTED, left, y, "Emitido el " + issued + " (hora de Lima)  ·  EMSafe",
                    Element.ALIGN_LEFT);
            String pageText = "Página " + writer.getPageNumber() + " de ";
            float width = base.getWidthPoint(pageText, 7.5f);
            float x = right - width - base.getWidthPoint("999", 7.5f);
            text(cb, base, 7.5f, MUTED, x, y, pageText, Element.ALIGN_LEFT);
            cb.addTemplate(total, x + width, y);
        }

        @Override
        public void onCloseDocument(PdfWriter writer, Document document) {
            total.beginText();
            total.setFontAndSize(base, 7.5f);
            total.setColorFill(MUTED);
            total.setTextMatrix(0, 0);
            // Al cerrar, el contador ya apunta a la página siguiente a la última.
            total.showText(String.valueOf(writer.getPageNumber() - 1));
            total.endText();
        }

        private static void text(PdfContentByte cb, BaseFont font, float size, Color color,
                                 float x, float y, String text, int align) {
            cb.beginText();
            cb.setFontAndSize(font, size);
            cb.setColorFill(color);
            cb.showTextAligned(align, text, x, y, 0);
            cb.endText();
        }
    }

    // ─── Datos del reporte ───────────────────────────────────────────────────

    private void writeMeta(Document doc, ComplianceReport r) throws DocumentException {
        doc.add(new Paragraph(r.getScope() == ReportScope.WORKER
                ? "Exposición ocupacional por trabajador" : "Exposición agregada por zona de planta", TITLE));
        spacer(doc, 6);

        PdfPTable meta = new PdfPTable(4);
        meta.setWidthPercentage(100);
        meta.setWidths(new float[]{1.1f, 2.4f, 1.1f, 2.4f});
        if (r.getScope() == ReportScope.WORKER) {
            metaPair(meta, "Trabajador", person(r.getSubjectWorkerId()));
        } else {
            metaPair(meta, "Alcance", "Todas las zonas (sin datos individuales)");
        }
        metaPair(meta, "Período", day(r.getPeriod().getFrom()) + " – " + day(r.getPeriod().getTo())
                + " (" + r.getPeriod().days() + " días)");
        metaPair(meta, "Emitido por", person(r.getGeneratedBy()));
        metaPair(meta, "Emitido el", issuedAt(r));
        doc.add(meta);
        spacer(doc, 10);
    }

    // ─── Resumen ─────────────────────────────────────────────────────────────

    private void writeWorkerSummary(Document doc, ComplianceReport r) throws DocumentException {
        List<DoseSnapshot> doses = r.getEntries().stream()
                .map(ReportEntry::getFinalDose)
                .filter(d -> d != null && d.getValue() != null)
                .toList();
        String unit = doses.isEmpty() ? "" : " " + unit(doses.get(0).getUnit());

        BigDecimal average = doses.isEmpty() ? null : doses.stream().map(DoseSnapshot::getValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(doses.size()), 2, RoundingMode.HALF_UP);
        BigDecimal max = doses.stream().map(DoseSnapshot::getValue).max(Comparator.naturalOrder()).orElse(null);
        BigDecimal maxPercentage = doses.stream().map(DoseSnapshot::getPercentage).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        long overWarning = warningOnlySessions(doses);
        long exceedances = doses.stream().filter(d -> !d.hasMargin()).count();

        PdfPTable cards = new PdfPTable(3);
        cards.setWidthPercentage(100);
        cards.setSpacingAfter(4);
        card(cards, "Jornadas", String.valueOf(doses.size()), "cerradas en el período", BRAND, BRAND_SOFT);
        card(cards, "Dosis promedio", average == null ? "—" : number(average, "#,##0"), unit.trim(),
                BRAND, BRAND_SOFT);
        card(cards, "Dosis máxima", max == null ? "—" : number(max, "#,##0"), unit.trim(), BRAND, BRAND_SOFT);
        card(cards, "Sobre la advertencia", String.valueOf(overWarning),
                "jornadas entre 80 % y 100 % del límite", overWarning > 0 ? AMBER : GREEN,
                overWarning > 0 ? AMBER_SOFT : GREEN_SOFT);
        card(cards, "Excedencias", String.valueOf(exceedances), "jornadas que alcanzaron el límite",
                exceedances > 0 ? RED : GREEN, exceedances > 0 ? RED_SOFT : GREEN_SOFT);
        card(cards, "Máximo % del límite", maxPercentage == null ? "—" : number(maxPercentage, "#,##0.#") + " %",
                "la jornada más expuesta", levelColor(maxPercentage), levelSoft(maxPercentage));
        doc.add(cards);
        spacer(doc, 8);
    }

    /**
     * Jornadas con 80 % o más del límite pero sin alcanzarlo. Las que llegan al 100 % van solo en la
     * tarjeta de excedencias: una jornada no se cuenta en las dos.
     */
    static long warningOnlySessions(List<DoseSnapshot> doses) {
        return doses.stream().filter(d -> d.getPercentage() != null
                && d.getPercentage().compareTo(WARNING_PERCENTAGE) >= 0 && d.hasMargin()).count();
    }

    private void writeZoneSummary(Document doc, ComplianceReport r) throws DocumentException {
        List<ZoneAggregate> zones = r.getEntries().stream().map(ReportEntry::getZoneAggregate)
                .filter(Objects::nonNull).toList();
        long readings = zones.stream().map(ZoneAggregate::getReadingCount).filter(Objects::nonNull)
                .mapToLong(Integer::longValue).sum();
        BigDecimal max = zones.stream().map(ZoneAggregate::getMaxValue).filter(Objects::nonNull)
                .max(Comparator.naturalOrder()).orElse(null);
        // Promedio ponderado por lecturas: una zona con 3 lecturas no pesa como una con 3.000.
        BigDecimal weighted = BigDecimal.ZERO;
        long weight = 0;
        for (ZoneAggregate z : zones) {
            if (z.getAverageValue() != null && z.getReadingCount() != null && z.getReadingCount() > 0) {
                weighted = weighted.add(z.getAverageValue().multiply(BigDecimal.valueOf(z.getReadingCount())));
                weight += z.getReadingCount();
            }
        }
        BigDecimal average = weight == 0 ? null : weighted.divide(BigDecimal.valueOf(weight), 2, RoundingMode.HALF_UP);

        PdfPTable cards = new PdfPTable(4);
        cards.setWidthPercentage(100);
        card(cards, "Zonas", String.valueOf(zones.size()), "con lecturas", BRAND, BRAND_SOFT);
        card(cards, "Lecturas", number(BigDecimal.valueOf(readings), "#,##0"), "de los sensores", BRAND, BRAND_SOFT);
        card(cards, "Promedio", average == null ? "—" : number(average, "#,##0.##"), "µT, ponderado",
                BRAND, BRAND_SOFT);
        card(cards, "Máximo", max == null ? "—" : number(max, "#,##0.##"), "µT", BRAND, BRAND_SOFT);
        doc.add(cards);
        spacer(doc, 8);
    }

    private void card(PdfPTable cards, String label, String value, String caption, Color accent, Color soft) {
        PdfPTable inner = new PdfPTable(1);
        inner.setWidthPercentage(100);
        PdfPCell l = plain(new Phrase(label.toUpperCase(new Locale("es")), font(7, Font.BOLD, accent)));
        l.setPaddingBottom(2);
        inner.addCell(l);
        inner.addCell(plain(new Phrase(value, font(15, Font.BOLD, accent))));
        PdfPCell c = plain(new Phrase(caption == null ? "" : caption, SMALL));
        c.setPaddingTop(1);
        inner.addCell(c);

        PdfPCell box = new PdfPCell(inner);
        box.setBackgroundColor(soft);
        box.setBorderColor(Color.WHITE);
        box.setBorderWidth(3);
        box.setBorderWidthLeft(4);
        box.setBorderColorLeft(accent);
        box.setPadding(7);
        cards.addCell(box);
    }

    // ─── Tablas ──────────────────────────────────────────────────────────────

    private void writeWorkerEntries(Document doc, ComplianceReport r) throws DocumentException {
        doc.add(new Paragraph("Exposición por jornada", H2));
        doc.add(new Paragraph("Dosis acumulada en cada jornada cerrada y su porcentaje del límite aplicable. "
                + "Verde: menos del 80 %; ámbar: entre 80 % y 100 %, sin llegar al límite; rojo: 100 % o más (excedencia).", SMALL));
        spacer(doc, 4);

        PdfPTable table = new PdfPTable(5);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{1.1f, 1.2f, 1.5f, 1f, 3.2f});
        table.setHeaderRows(1);
        header(table, "Fecha", "Jornada", "Dosis", "% del límite", "Origen de la cifra");

        List<ReportEntry> closed = r.getEntries().stream().filter(e -> !isOpenSessionAction(e)).toList();
        List<ReportEntry> open = r.getEntries().stream().filter(PdfReportRenderer::isOpenSessionAction).toList();

        int row = 0;
        for (ReportEntry e : closed) {
            Color bg = (row++ % 2 == 1) ? ROW_ALT : Color.WHITE;
            cell(table, e.getEntryDate() != null ? day(e.getEntryDate()) : "—", bg, Element.ALIGN_LEFT);
            cell(table, shortRef(e.getSessionId()), bg, Element.ALIGN_LEFT);
            cell(table, dose(e), bg, Element.ALIGN_RIGHT);
            percentageCell(table, e.getFinalDose());
            cell(table, sources(e.sourceReferences()), bg, Element.ALIGN_LEFT);
        }
        if (closed.isEmpty()) {
            PdfPCell empty = new PdfPCell(new Phrase("Sin jornadas cerradas en el período.", SMALL));
            empty.setColspan(5);
            empty.setPadding(8);
            empty.setBorderColor(BORDER);
            table.addCell(empty);
        }
        doc.add(table);

        if (!open.isEmpty()) {
            writeOpenSessionActions(doc, open);
        }
    }

    /**
     * Una entrada que solo trae una medida: la fábrica la crea cuando la jornada de la medida no
     * está entre las cerradas del período (sigue abierta o no se conoce). No tiene dosis.
     */
    static boolean isOpenSessionAction(ReportEntry e) {
        return e.getSessionId() == null && e.getZoneAggregate() == null
                && (e.getFinalDose() == null || e.getFinalDose().getValue() == null)
                && e.getSources().stream().anyMatch(s -> s.getType() == ReportEntrySource.SourceType.ACTION);
    }

    private void writeOpenSessionActions(Document doc, List<ReportEntry> open) throws DocumentException {
        spacer(doc, 10);
        doc.add(new Paragraph("Medidas sobre jornadas en curso", H3));
        doc.add(new Paragraph("Medidas preventivas registradas en el período sobre una jornada que todavía no ha "
                + "cerrado (o que no está asociada a una jornada). No tienen dosis porque la cifra oficial solo "
                + "existe al cerrar la jornada; aparecerán junto a ella en la tabla anterior en un reporte emitido "
                + "después del cierre.", SMALL));
        spacer(doc, 4);

        PdfPTable table = new PdfPTable(3);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{1.1f, 1.2f, 5.7f});
        table.setHeaderRows(1);
        header(table, "Fecha", "Jornada", "Medida y origen");
        int row = 0;
        for (ReportEntry e : open) {
            Color bg = (row++ % 2 == 1) ? ROW_ALT : Color.WHITE;
            cell(table, e.getEntryDate() != null ? day(e.getEntryDate()) : "—", bg, Element.ALIGN_LEFT);
            cell(table, "Sin cerrar", bg, Element.ALIGN_LEFT);
            cell(table, sources(e.sourceReferences()), bg, Element.ALIGN_LEFT);
        }
        doc.add(table);
    }

    private void writeZoneEntries(Document doc, ComplianceReport r) throws DocumentException {
        doc.add(new Paragraph("Exposición agregada por zona", H2));
        doc.add(new Paragraph(
                "Reporte consolidado: no contiene datos individuales de trabajadores.", SMALL));
        spacer(doc, 4);

        PdfPTable table = new PdfPTable(4);
        table.setWidthPercentage(100);
        table.setWidths(new float[]{2.4f, 1.2f, 1.2f, 1f});
        table.setHeaderRows(1);
        header(table, "Zona", "Promedio (µT)", "Máximo (µT)", "Lecturas");

        int row = 0;
        for (ReportEntry e : r.getEntries()) {
            Color bg = (row++ % 2 == 1) ? ROW_ALT : Color.WHITE;
            ZoneAggregate z = e.getZoneAggregate();
            cell(table, z != null ? zone(z.getZoneId()) : "—", bg, Element.ALIGN_LEFT);
            cell(table, z != null && z.getAverageValue() != null
                    ? number(z.getAverageValue(), "#,##0.##") : "—", bg, Element.ALIGN_RIGHT);
            cell(table, z != null && z.getMaxValue() != null
                    ? number(z.getMaxValue(), "#,##0.##") : "—", bg, Element.ALIGN_RIGHT);
            cell(table, z != null && z.getReadingCount() != null
                    ? String.valueOf(z.getReadingCount()) : "—", bg, Element.ALIGN_RIGHT);
        }
        if (r.getEntries().isEmpty()) {
            PdfPCell empty = new PdfPCell(new Phrase("Sin lecturas de zona en el período.", SMALL));
            empty.setColspan(4);
            empty.setPadding(8);
            empty.setBorderColor(BORDER);
            table.addCell(empty);
        }
        doc.add(table);
    }

    /** Las notas de trazabilidad van juntas después de la tabla, no dentro de ella. */
    private void writeTraceNotes(Document doc, ComplianceReport r) throws DocumentException {
        List<String> notes = r.getEntries().stream()
                .flatMap(e -> e.getTraceNotes().stream()
                        .map(n -> (e.getEntryDate() != null ? day(e.getEntryDate()) + " · " : "")
                                + "Jornada " + shortRef(e.getSessionId()) + ": " + n.displayCause()))
                .toList();
        if (notes.isEmpty()) return;

        spacer(doc, 10);
        doc.add(new Paragraph("Notas de trazabilidad", H2));
        doc.add(new Paragraph("La cifra se informa igual; la nota indica que proviene de datos incompletos "
                + "o sincronizados después.", SMALL));
        spacer(doc, 2);
        for (String note : notes) {
            Paragraph p = new Paragraph("•  " + printable(note), BODY);
            p.setIndentationLeft(6);
            doc.add(p);
        }
    }

    // ─── Evidencia ───────────────────────────────────────────────────────────

    private void writeEvidence(Document doc, ComplianceReport r) throws DocumentException {
        spacer(doc, 12);
        // Título y recuadro en una sola tabla indivisible: el título no queda solo al pie de página.
        PdfPTable box = new PdfPTable(1);
        box.setWidthPercentage(100);
        box.setKeepTogether(true);
        PdfPCell title = plain(new Phrase("Evidencia de integridad", H2));
        title.setPaddingBottom(6);
        box.addCell(title);
        Paragraph content = new Paragraph();
        content.setLeading(0, 1.35f);
        content.add(new Chunk("Huella digital de las cifras oficiales (" + r.getEvidenceDigest().getAlgorithm()
                + ")\n", LABEL));
        content.add(new Chunk(r.getEvidenceDigest().getValue() + "\n\n", MONO));
        content.add(new Chunk("Se calcula sobre el contenido del reporte (jornadas, dosis, límites, referencias "
                + "de origen y notas), no sobre este archivo. Si se altera una cifra guardada, la huella deja de "
                + "coincidir. Cada versión del reporte tiene la suya. El anexo de IA no forma parte de esta "
                + "huella.\n", BODY));
        long missing = r.entriesWithoutSource();
        content.add(new Chunk(missing == 0
                ? "Trazabilidad: todas las cifras de este reporte tienen al menos una referencia de origen."
                : "Trazabilidad: " + missing + " entrada(s) sin referencia de origen.",
                font(9, Font.BOLD, missing == 0 ? GREEN : RED)));
        PdfPCell cell = new PdfPCell(content);
        cell.setBackgroundColor(BRAND_SOFT);
        cell.setBorderColor(BORDER);
        cell.setPadding(9);
        box.addCell(cell);
        doc.add(box);
    }

    // ─── Anexo de IA ─────────────────────────────────────────────────────────

    private void writeAiAnnex(Document doc, ComplianceReport r, ReportAiAnnex a) throws DocumentException {
        doc.newPage();
        doc.add(new Paragraph("Anexo · Análisis consultivo generado por IA", TITLE));
        spacer(doc, 4);
        doc.add(new Paragraph("Lectura del período elaborada por el módulo AI Forecasting en el momento de emitir "
                + "este reporte y guardada con él: cada exportación muestra este mismo texto. No modifica las "
                + "cifras oficiales ni las decisiones; la decisión corresponde al Responsable de SSO.", SMALL));
        spacer(doc, 8);

        if (!a.isAvailable()) {
            PdfPTable box = new PdfPTable(1);
            box.setWidthPercentage(100);
            PdfPCell cell = new PdfPCell(new Phrase(orDash(a.getNote()), font(10, Font.BOLD, MUTED)));
            cell.setBackgroundColor(ROW_ALT);
            cell.setBorderColor(BORDER);
            cell.setPadding(12);
            box.addCell(cell);
            doc.add(box);
            writeAnnexDigest(doc, a);
            return;
        }

        // Etiqueta de origen y fecha
        PdfPTable tag = new PdfPTable(new float[]{1.3f, 4f});
        tag.setWidthPercentage(100);
        PdfPCell badge = new PdfPCell(new Phrase(a.isLlm() ? "IA (Gemini)" : "Reglas automáticas",
                font(9, Font.BOLD, Color.WHITE)));
        badge.setBackgroundColor(a.isLlm() ? AI : MUTED);
        badge.setBorder(Rectangle.NO_BORDER);
        badge.setHorizontalAlignment(Element.ALIGN_CENTER);
        badge.setPadding(5);
        tag.addCell(badge);
        String origin = (a.isLlm() && a.getModel() != null ? "Modelo " + a.getModel() + "  ·  " : "")
                + (a.getGeneratedAt() != null ? "Generado el " + limaStamp(a.getGeneratedAt()) + " (hora de Lima)" : "")
                + (r.getScope() == ReportScope.WORKER
                ? "  ·  Se muestran solo los hallazgos y recomendaciones de este trabajador."
                : "  ·  Sin datos individuales.");
        PdfPCell originCell = plain(new Phrase(printable(origin), SMALL));
        originCell.setPaddingLeft(8);
        originCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        tag.addCell(originCell);
        doc.add(tag);
        spacer(doc, 8);

        doc.add(new Paragraph("Resumen del período", H3));
        doc.add(new Paragraph(orDash(a.getSummary()), BODY));
        spacer(doc, 8);

        doc.add(new Paragraph("Hallazgos", H3));
        spacer(doc, 3);
        if (a.getFindings().isEmpty()) {
            doc.add(new Paragraph("Sin hallazgos para este alcance.", SMALL));
        } else {
            PdfPTable t = new PdfPTable(new float[]{1.4f, 6f});
            t.setWidthPercentage(100);
            a.getFindings().stream()
                    .sorted(Comparator.comparingInt(f -> findingRank(f.level())))
                    .forEach(f -> chipRow(t, findingLabel(f.level()), findingColor(f.level()),
                            findingSoft(f.level()), new Phrase(orDash(f.text()), BODY)));
            doc.add(t);
        }
        spacer(doc, 8);

        doc.add(new Paragraph("Recomendaciones preventivas", H3));
        spacer(doc, 3);
        if (a.getRecommendations().isEmpty()) {
            doc.add(new Paragraph("Sin recomendaciones para este alcance.", SMALL));
        } else {
            PdfPTable t = new PdfPTable(new float[]{1.4f, 6f});
            t.setWidthPercentage(100);
            a.getRecommendations().stream()
                    .sorted(Comparator.comparingInt(rec -> priorityRank(rec.priority())))
                    .forEach(rec -> {
                        Phrase text = new Phrase();
                        text.add(new Chunk(orDash(rec.action()), BODY_BOLD));
                        if (rec.reason() != null && !rec.reason().isBlank()) {
                            text.add(new Chunk("\n" + printable(rec.reason()), SMALL));
                        }
                        chipRow(t, priorityLabel(rec.priority()), priorityColor(rec.priority()),
                                priorityColorSoft(rec.priority()), text);
                    });
            doc.add(t);
        }
        spacer(doc, 8);

        if (a.getDataQuality() != null && !a.getDataQuality().isBlank()) {
            doc.add(new Paragraph("Calidad de los datos", H3));
            doc.add(new Paragraph(printable(a.getDataQuality()), BODY));
            spacer(doc, 8);
        }

        PdfPTable disclaimer = new PdfPTable(1);
        disclaimer.setWidthPercentage(100);
        PdfPCell d = new PdfPCell(new Phrase("Aviso: " + orDash(a.getDisclaimer()), font(8.5f, Font.ITALIC, TEXT)));
        d.setBackgroundColor(AI_SOFT);
        d.setBorderColor(BORDER);
        d.setPadding(8);
        disclaimer.addCell(d);
        doc.add(disclaimer);

        writeAnnexDigest(doc, a);
    }

    private void writeAnnexDigest(Document doc, ReportAiAnnex a) throws DocumentException {
        spacer(doc, 8);
        Paragraph p = new Paragraph();
        p.add(new Chunk("Huella propia del anexo (" + a.getContentDigestAlgorithm() + "): ", LABEL));
        p.add(new Chunk(a.getContentDigest() + "\n", MONO));
        p.add(new Chunk("Es independiente de la huella de las cifras oficiales: certifica que este texto es el "
                + "que se guardó al emitir el reporte, no que su contenido sea correcto.", SMALL));
        doc.add(p);
    }

    private void chipRow(PdfPTable t, String label, Color color, Color soft, Phrase text) {
        PdfPCell chip = new PdfPCell(new Phrase(label, font(7.5f, Font.BOLD, color)));
        chip.setBackgroundColor(soft);
        chip.setBorderColor(Color.WHITE);
        chip.setBorderWidth(2);
        chip.setHorizontalAlignment(Element.ALIGN_CENTER);
        chip.setVerticalAlignment(Element.ALIGN_MIDDLE);
        chip.setPadding(4);
        t.addCell(chip);
        PdfPCell body = new PdfPCell(text);
        body.setBorderColor(Color.WHITE);
        body.setBorderWidth(2);
        body.setBorderWidthLeft(3);
        body.setBorderColorLeft(color);
        body.setPadding(5);
        t.addCell(body);
    }

    private static int findingRank(String level) {
        return switch (level == null ? "" : level) {
            case "CRITICO" -> 0;
            case "ATENCION" -> 1;
            default -> 2;
        };
    }

    private static String findingLabel(String level) {
        return switch (level == null ? "" : level) {
            case "CRITICO" -> "CRÍTICO";
            case "ATENCION" -> "ATENCIÓN";
            default -> "INFO";
        };
    }

    private static Color findingColor(String level) {
        return switch (level == null ? "" : level) {
            case "CRITICO" -> RED;
            case "ATENCION" -> AMBER;
            default -> BLUE;
        };
    }

    private static Color findingSoft(String level) {
        return switch (level == null ? "" : level) {
            case "CRITICO" -> RED_SOFT;
            case "ATENCION" -> AMBER_SOFT;
            default -> BLUE_SOFT;
        };
    }

    private static int priorityRank(String priority) {
        return switch (priority == null ? "" : priority) {
            case "ALTA" -> 0;
            case "MEDIA" -> 1;
            default -> 2;
        };
    }

    private static String priorityLabel(String priority) {
        return "PRIORIDAD " + (priority == null ? "BAJA" : priority);
    }

    private static Color priorityColor(String priority) {
        return switch (priority == null ? "" : priority) {
            case "ALTA" -> RED;
            case "MEDIA" -> AMBER;
            default -> GREEN;
        };
    }

    private static Color priorityColorSoft(String priority) {
        return switch (priority == null ? "" : priority) {
            case "ALTA" -> RED_SOFT;
            case "MEDIA" -> AMBER_SOFT;
            default -> GREEN_SOFT;
        };
    }

    // ─── Ayudas de dibujo ────────────────────────────────────────────────────

    private static Font font(float size, int style, Color color) {
        return new Font(Fonts.of(style), size, Font.NORMAL, color);
    }

    /**
     * El texto con cada carácter que la fuente no puede dibujar sustituido por {@link #MISSING_GLYPH}
     * (un emoji, un ideograma…): sin esto, OpenPDF lo omitiría sin avisar. Los saltos de línea se
     * conservan y los modificadores invisibles (unión de emojis, selectores de variante) se quitan,
     * para que un emoji compuesto deje una sola marca.
     */
    static String printable(String text) {
        if (text == null || text.isEmpty()) return text;
        StringBuilder sb = new StringBuilder(text.length());
        boolean lastWasMissing = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n' || cp == '\r' || cp == '\t') {
                sb.appendCodePoint(cp);
                lastWasMissing = false;
            } else if (Character.getType(cp) == Character.FORMAT || (cp >= 0xFE00 && cp <= 0xFE0F)
                    || (cp >= 0x1F3FB && cp <= 0x1F3FF)) {
                // invisible: se quita (ZWJ, selectores de variante, tonos de piel)
            } else if (Character.isISOControl(cp)) {
                sb.append(' ');
                lastWasMissing = false;
            } else if (drawable(cp)) {
                sb.appendCodePoint(cp);
                lastWasMissing = false;
            } else if (!lastWasMissing) {
                sb.append(MISSING_GLYPH);
                lastWasMissing = true;
            }
        }
        return sb.toString();
    }

    private static boolean drawable(int cp) {
        return Fonts.REGULAR.charExists(cp) && Fonts.BOLD.charExists(cp) && Fonts.ITALIC.charExists(cp);
    }

    private static void spacer(Document doc, float height) throws DocumentException {
        Paragraph p = new Paragraph(" ", new Font(Fonts.REGULAR, 1));
        p.setSpacingAfter(height);
        doc.add(p);
    }

    private static PdfPCell plain(Phrase phrase) {
        PdfPCell cell = new PdfPCell(phrase);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(0);
        return cell;
    }

    private void metaPair(PdfPTable table, String label, String value) {
        PdfPCell l = plain(new Phrase(label, LABEL));
        l.setPaddingBottom(4);
        PdfPCell v = plain(new Phrase(printable(value), BODY_BOLD));
        v.setPaddingBottom(4);
        table.addCell(l);
        table.addCell(v);
    }

    private void header(PdfPTable table, String... labels) {
        for (String label : labels) {
            PdfPCell cell = new PdfPCell(new Phrase(label, TABLE_HEAD));
            cell.setBackgroundColor(BRAND);
            cell.setBorderColor(BRAND);
            cell.setPadding(5);
            table.addCell(cell);
        }
    }

    private void cell(PdfPTable table, String text, Color background, int align) {
        PdfPCell cell = new PdfPCell(new Phrase(printable(text), BODY));
        cell.setBackgroundColor(background);
        cell.setBorderColor(BORDER);
        cell.setBorderWidth(0.5f);
        cell.setPadding(4);
        cell.setHorizontalAlignment(align);
        table.addCell(cell);
    }

    private void percentageCell(PdfPTable table, DoseSnapshot d) {
        BigDecimal p = d == null ? null : d.getPercentage();
        PdfPCell cell = new PdfPCell(new Phrase(p == null ? "—" : number(p, "#,##0.#") + " %",
                font(9, Font.BOLD, p == null ? MUTED : levelColor(p))));
        cell.setBackgroundColor(p == null ? Color.WHITE : levelSoft(p));
        cell.setBorderColor(BORDER);
        cell.setBorderWidth(0.5f);
        cell.setPadding(4);
        cell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        table.addCell(cell);
    }

    /** Verde por debajo del 80 %, ámbar desde 80 % sin llegar al 100 %, rojo desde 100 %: igual que las tarjetas. */
    static Color levelColor(BigDecimal percentage) {
        if (percentage == null) return MUTED;
        if (percentage.compareTo(LIMIT_PERCENTAGE) >= 0) return RED;
        if (percentage.compareTo(WARNING_PERCENTAGE) >= 0) return AMBER;
        return GREEN;
    }

    private static Color levelSoft(BigDecimal percentage) {
        if (percentage == null) return ROW_ALT;
        if (percentage.compareTo(LIMIT_PERCENTAGE) >= 0) return RED_SOFT;
        if (percentage.compareTo(WARNING_PERCENTAGE) >= 0) return AMBER_SOFT;
        return GREEN_SOFT;
    }

    private String dose(ReportEntry e) {
        DoseSnapshot d = e.getFinalDose();
        if (d == null || d.getValue() == null) return "—";
        return number(d.getValue(), "#,##0") + " " + unit(d.getUnit());
    }

    /** De dónde sale cada cifra, en palabras y con referencias cortas. */
    private String sources(List<ReportEntrySource> sources) {
        if (sources.isEmpty()) return "Sin referencia";
        List<String> parts = sources.stream().map(s -> switch (s.getType()) {
            case SESSION -> "Jornada " + shortRef(s.getRef());
            case EXCEEDANCE -> "Excedencia " + shortRef(s.getRef());
            case ALERT -> "Alerta " + shortRef(s.getRef());
            case ACTION -> "Medida #" + s.getRef();
        }).distinct().toList();
        return String.join(" · ", parts);
    }

    private String person(Long userId) {
        if (userId == null) return "—";
        return names.personName(userId).orElse("usuario #" + userId);
    }

    private String zone(Long zoneId) {
        if (zoneId == null) return "—";
        return names.zoneName(zoneId).orElse("zona #" + zoneId);
    }

    /** {@code generatedAt} se guarda con la hora del servidor (LocalDateTime.now()); se muestra en Lima. */
    private static String issuedAt(ComplianceReport r) {
        return r.getGeneratedAt() == null ? "—"
                : r.getGeneratedAt().atZone(ZoneId.systemDefault()).withZoneSameInstant(LIMA).format(STAMP);
    }

    /** Un instante guardado en UTC, en hora de Lima. */
    private static String limaStamp(LocalDateTime utc) {
        return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(LIMA).format(STAMP);
    }

    private static String day(LocalDate date) {
        return date == null ? "—" : date.format(DAY);
    }

    private static String orDash(String text) {
        return text == null || text.isBlank() ? "—" : printable(text);
    }

    /**
     * Los primeros 8 caracteres de un UUID: basta para cruzarlo con el sistema
     * y no ocupa media página. Los ids numéricos van enteros.
     */
    private static String shortRef(String ref) {
        if (ref == null || ref.isBlank()) return "—";
        return ref.length() > 12 && ref.charAt(8) == '-' ? ref.substring(0, 8) : ref;
    }

    /** El backend guarda la unidad en ASCII ("uT*s"); en el documento se escribe µT·s. */
    private static String unit(String unit) {
        return unit == null ? "" : unit.replace("uT", "µT").replace('*', '·');
    }

    private static String number(BigDecimal value, String pattern) {
        DecimalFormat format = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(value);
    }
}
