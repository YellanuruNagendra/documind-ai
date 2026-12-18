package com.documind.rag;

import java.util.UUID;
import com.documind.common.ApiException;
import com.documind.retrieval.VectorRetrievalRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class QuestionLimiter {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final VectorRetrievalRepository retrieval;
    private final RagSettings settings;
    public QuestionLimiter(JdbcTemplate jdbc,TransactionTemplate transactions,VectorRetrievalRepository retrieval,RagSettings settings) {
        this.jdbc=jdbc;this.transactions=transactions;this.retrieval=retrieval;this.settings=settings;
    }
    public UUID reserve(UUID owner,UUID collection) {
        return transactions.execute(status->{
            jdbc.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE",owner);
            if(!retrieval.ownsCollection(owner,collection))throw ApiException.notFound();
            jdbc.update("DELETE FROM rag_request_events WHERE owner_user_id=? AND created_at<now()-interval '1 day'",owner);
            int count=jdbc.queryForObject("SELECT count(*) FROM rag_request_events WHERE owner_user_id=? AND created_at>now()-interval '1 minute'",Integer.class,owner);
            if(count>=settings.requestsPerMinute())throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"QUESTION_LIMIT","Question limit reached. Please try again in a minute.");
            UUID id=UUID.randomUUID();jdbc.update("INSERT INTO rag_request_events(id,owner_user_id) VALUES (?,?)",id,owner);return id;
        });
    }
}
