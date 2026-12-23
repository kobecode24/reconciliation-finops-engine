package com.finops.gateway.service;

import com.finops.gateway.exception.FileValidationException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileValidationServiceTest {

    private final FileValidationService service = new FileValidationService();

    @ParameterizedTest
    @CsvSource({
            "a.csv,CSV", "a.XLSX,XLSX", "a.sta,MT940", "a.940,MT940", "a.bai,BAI2", "a.ret,CNAB",
            "a.ach,NACHA", "a.aba,ABA", "a.cfonb,CFONB120", "a.camt053,CAMT053"})
    void everySupportedFormatCanBeUploaded(String filename, String type) {
        service.validateFilename(filename);
        assertThat(service.extractFileType(filename)).isEqualTo(type);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "noextension", "a.exe", "a.csv.sh", "a.xls"})
    void otherFilesAreRejected(String filename) {
        assertThatThrownBy(() -> service.validateFilename(filename)).isInstanceOf(FileValidationException.class);
    }
}
