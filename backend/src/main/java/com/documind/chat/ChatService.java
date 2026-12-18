package com.documind.chat;

import java.util.*;
import com.documind.chat.ChatDtos.*;
import com.documind.chat.ChatDtos.Session;
import com.documind.common.ApiException;
import com.documind.rag.*;
import com.documind.rag.RagDtos.Answer;
import com.documind.llm.QuestionRewriter.History;
import com.documind.retrieval.VectorRetrievalRepository;
import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ChatService {
    private static final Logger LOG=LoggerFactory.getLogger(ChatService.class);
    private final ChatRepository chats;
    private final RagService rag;
    private final VectorRetrievalRepository retrieval;
    private final TransactionTemplate transactions;
    public ChatService(ChatRepository chats,RagService rag,VectorRetrievalRepository retrieval,TransactionTemplate transactions){this.chats=chats;this.rag=rag;this.retrieval=retrieval;this.transactions=transactions;}
    private void text(String text){if(text!=null && text.codePoints().anyMatch(cp->(Character.isISOControl(cp) && cp!='\n' && cp!='\t') || (cp>=Character.MIN_SURROGATE && cp<=Character.MAX_SURROGATE)))throw new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","Text contains unsupported control characters.");}
    public Session create(UUID owner,UUID collection,Create input){text(input.title());return transactions.execute(status->{
        chats.lockOwner(owner);chats.lockCollection(owner,collection);
        if(chats.count(owner,null)>=500)throw new ApiException(HttpStatus.CONFLICT,"CHAT_LIMIT","The workspace is limited to 500 conversations.");
        UUID id=UUID.randomUUID();chats.insert(owner,collection,id,input.title());return chats.get(owner,id);
    });}
    public SessionPage list(UUID owner,UUID collection,int page,int size){return transactions.execute(status->{
        if(collection!=null)chats.lockCollection(owner,collection);
        return new SessionPage(chats.list(owner,collection,size,(long)page*size),page,size,chats.count(owner,collection));
    });}
    private Session lock(UUID owner,UUID id){var chat=chats.get(owner,id);chats.lockCollection(owner,chat.collectionId());chats.lock(owner,id);chats.recover(owner,id);return chats.get(owner,id);}
    public Session get(UUID owner,UUID id){return transactions.execute(status->lock(owner,id));}
    public Session rename(UUID owner,UUID id,Rename input){text(input.title());return transactions.execute(status->{lock(owner,id);chats.rename(owner,id,input.title());return chats.get(owner,id);});}
    public void delete(UUID owner,UUID id){transactions.executeWithoutResult(status->{lock(owner,id);chats.delete(owner,id);});}
    public MessagePage messages(UUID owner,UUID id,Long before,int size){return transactions.execute(status->{
        lock(owner,id);var rows=new ArrayList<>(chats.messages(owner,id,before,size+1));boolean more=rows.size()>size;
        if(more)rows.removeLast();Collections.reverse(rows);
        return new MessagePage(List.copyOf(rows),more?rows.getFirst().sequence():null,more);
    });}
    private Turn turn(List<Message> messages){if(messages.size()!=2)throw new IllegalStateException("Incomplete stored turn");return new Turn(messages.get(0),messages.get(1));}
    public Turn send(UUID owner,UUID id,Send input){
        text(input.content());
        var reservation=transactions.execute(status->{
            var chat=lock(owner,id);var previous=chats.turn(owner,id,input.clientRequestId());
            if(!previous.isEmpty()) {
                if(!previous.getFirst().content().equals(input.content()))throw new ApiException(HttpStatus.CONFLICT,"REQUEST_CONFLICT","This request ID was already used for another question.");
                if(previous.getLast().status().equals("PROCESSING"))throw new ApiException(HttpStatus.CONFLICT,"CHAT_BUSY","This question is still being answered. Refresh the conversation shortly.");
                return new Reservation(chat,turn(previous),List.of());
            }
            if(chats.pending(owner,id))throw new ApiException(HttpStatus.CONFLICT,"CHAT_BUSY","A question is already being answered in this conversation.");
            long sequence=chats.nextSequence(owner,id);
            if(sequence>=1000)throw new ApiException(HttpStatus.CONFLICT,"MESSAGE_LIMIT","Start a new conversation after 500 questions.");
            var history=new ArrayList<>(chats.messages(owner,id,null,8));Collections.reverse(history);
            var context=history.stream().filter(message->message.status().equals("COMPLETE"))
                    .map(message->new History(message.role(),message.content())).toList();
            chats.reserve(owner,chat,input,sequence);return new Reservation(chat,null,context);
        });
        if(reservation.cached()!=null)return reservation.cached();
        try {
            Answer answer=rag.ask(owner,reservation.chat().collectionId(),input.content(),reservation.history());
            return transactions.execute(status->{
                // Collection -> documents -> session matches source deletion ordering; no locks span provider calls.
                chats.lockCollection(owner,reservation.chat().collectionId());
                var current=retrieval.currentCitations(owner,reservation.chat().collectionId(),answer.citations());
                chats.lock(owner,id);
                if(!chats.stillPending(owner,id,input.clientRequestId()))throw new ApiException(HttpStatus.CONFLICT,"TURN_EXPIRED","This question was interrupted. Refresh and ask again.");
                boolean valid=answer.citations().stream().allMatch(citation->{
                    var chunk=current.get(citation.chunkId());
                    return chunk!=null && owner.equals(chunk.ownerId()) && answer.collectionId().equals(chunk.collectionId())
                            && citation.documentId().equals(chunk.documentId()) && citation.documentName().equals(chunk.documentName())
                            && citation.pageStart()==chunk.pageStart() && citation.pageEnd()==chunk.pageEnd() && citation.pageKind().equals(chunk.pageKind())
                            && chunk.text().contains(citation.excerpt());
                });
                Answer saved=valid?answer:new Answer(answer.requestId(),answer.collectionId(),"ABSTAINED",RagDtos.ABSTENTION,List.of(),"UNVALIDATED_EVIDENCE",answer.retrieval(),
                        answer.llmProvider(),answer.llmModel(),answer.embeddingProvider(),answer.embeddingModel(),answer.developmentMode());
                chats.complete(owner,id,input.clientRequestId(),saved);
                var pair=turn(chats.turn(owner,id,input.clientRequestId()));chats.cite(owner,reservation.chat(),pair.assistant(),saved);
                chats.clearPending(owner,id,input.clientRequestId());return pair;
            });
        } catch(RuntimeException failure) {
            String code=failure instanceof ApiException api?api.code():"ANSWER_FAILED";
            String message=failure instanceof ApiException api?api.getMessage():"The answer could not be completed. Please try again.";
            try {transactions.executeWithoutResult(status->{chats.lock(owner,id);chats.fail(owner,id,input.clientRequestId(),code,message);});}
            catch(RuntimeException ignored){LOG.warn("Unable to save failed chat turn ({})",ignored.getClass().getSimpleName());}
            throw failure;
        }
    }
    private record Reservation(Session chat,Turn cached,List<History> history) {}
    public Feedback feedback(UUID owner,UUID message,FeedbackInput input){
        text(input.reason());if(input.rating()==0)throw new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","Choose helpful or not helpful.");
        return transactions.execute(status->{var stored=chats.lockMessage(owner,message);
            if(!stored.role().equals("ASSISTANT") || !stored.status().equals("COMPLETE"))throw new ApiException(HttpStatus.CONFLICT,"FEEDBACK_UNAVAILABLE","Feedback is available for completed answers only.");
            chats.feedback(owner,message,input);return chats.lockMessage(owner,message).feedback();
        });
    }
    public void removeFeedback(UUID owner,UUID message){transactions.executeWithoutResult(status->{chats.lockMessage(owner,message);chats.removeFeedback(owner,message);});}
}
