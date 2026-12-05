package com.generalform.batch;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.batch.core.StepExecution;
import org.springframework.batch.core.annotation.BeforeStep;
import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.support.AbstractItemStreamItemReader;
import org.springframework.context.annotation.Scope;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Streaming reader for bulk imports: accepts .csv (Apache Commons CSV) and
 * .xlsx (Apache POI XSSF) files, mapping the first row to headers.
 *
 * The input file path is taken from the job parameters in {@link BeforeStep},
 * so the component can be a plain step-scoped bean (no SpEL at startup).
 */
@Component
@Scope(value = "step", proxyMode = ScopedProxyMode.TARGET_CLASS)
public class ExcelImportItemReader extends AbstractItemStreamItemReader<Map<String, String>> {

    private Path file;
    private Iterator<Map<String, String>> iterator;

    public ExcelImportItemReader() {
        this.setName("excelImportReader");
    }

    @BeforeStep
    public void resolveInputFile(StepExecution stepExecution) {
        this.file = Path.of(stepExecution.getJobParameters().getString("inputFile"));
    }

    @Override
    public void open(ExecutionContext executionContext) {
        super.open(executionContext);
        this.iterator = parse(file).iterator();
    }

    @Override
    public Map<String, String> read() {
        return iterator != null && iterator.hasNext() ? iterator.next() : null;
    }

    private List<Map<String, String>> parse(Path file) {
        String fileName = file.getFileName().toString().toLowerCase();
        if (fileName.endsWith(".csv")) {
            return parseCsv(file);
        }
        if (fileName.endsWith(".xlsx")) {
            return parseXlsx(file);
        }
        throw new IllegalArgumentException("Unsupported file type: " + fileName + " (expected .csv or .xlsx)");
    }

    private List<Map<String, String>> parseCsv(Path file) {
        List<Map<String, String>> rows = new ArrayList<>();
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .build();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
             CSVParser parser = format.parse(reader)) {
            for (CSVRecord record : parser) {
                Map<String, String> row = new LinkedHashMap<>();
                record.toMap().forEach((k, v) -> row.put(k == null ? "" : k, v == null ? "" : v));
                if (!row.isEmpty()) {
                    rows.add(row);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read CSV file " + file, e);
        }
        return rows;
    }

    private List<Map<String, String>> parseXlsx(Path file) {
        List<Map<String, String>> rows = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(file))) {
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) {
                return rows;
            }
            Iterator<Row> rowIterator = sheet.iterator();
            if (!rowIterator.hasNext()) {
                return rows;
            }
            List<String> headers = new ArrayList<>();
            for (Cell cell : rowIterator.next()) {
                headers.add(formatter.formatCellValue(cell));
            }
            while (rowIterator.hasNext()) {
                Row row = rowIterator.next();
                Map<String, String> data = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    Cell cell = row.getCell(i);
                    data.put(headers.get(i), cell == null ? "" : formatter.formatCellValue(cell));
                }
                if (data.values().stream().anyMatch(v -> v != null && !v.isBlank())) {
                    rows.add(data);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read XLSX file " + file, e);
        }
        return rows;
    }
}