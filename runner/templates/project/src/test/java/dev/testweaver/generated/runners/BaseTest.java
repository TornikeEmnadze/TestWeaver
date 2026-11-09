package dev.testweaver.generated.runners;

import dev.testweaver.generated.config.TestConfig;
import dev.testweaver.generated.steps.LibrarySteps;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;

public abstract class BaseTest {
    protected LibrarySteps librarySteps;

    @BeforeClass(alwaysRun = true)
    public void setUpSteps() throws Exception {
        librarySteps = new LibrarySteps(TestConfig.fromEnvironment());
    }

    @AfterClass(alwaysRun = true)
    public void saveResults() throws Exception {
        if (librarySteps != null) librarySteps.finish();
    }
}
