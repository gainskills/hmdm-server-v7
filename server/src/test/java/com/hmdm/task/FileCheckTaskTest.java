package com.hmdm.task;

import com.hmdm.persistence.UnsecureDAO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.mockito.Mockito.*;

class FileCheckTaskTest {
    @Test
    void importsOnlyCustomerFilesDuringReplacement(@TempDir Path directory) throws Exception {
        var dao = mock(UnsecureDAO.class);
        when(dao.isSingleCustomer()).thenReturn(true);
        Files.createTempFile(directory, ".upload-", ".tmp");
        Files.createTempFile(directory, ".previous-", ".tmp");
        Files.createFile(directory.resolve("customer.tmp"));
        new FileCheckTask(dao, directory.toString()).run();
        verify(dao).insertUploadedFile(any());
        verify(dao).getUploadedFileByPath(1, "customer.tmp");
    }
}
