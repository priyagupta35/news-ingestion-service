package news_ingestion_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import com.techpulse.ingestion.NewsIngestionServiceApplication;

@SpringBootTest(classes = NewsIngestionServiceApplication.class)
@ActiveProfiles("test")
class NewsIngestionServiceApplicationTests {

    @Test
    void contextLoads() {
    }
}
