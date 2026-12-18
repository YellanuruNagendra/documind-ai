package com.documind.chat;

import java.util.*;
import com.documind.chat.ChatDtos.*;
import com.documind.chat.ChatDtos.Session;
import com.documind.common.ApiException;
import com.documind.rag.RagDtos.Answer;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;

@Repository
public class ChatRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private static final String SCOPE=" FROM chat_sessions s JOIN knowledge_collections c ON c.id=s.collection_id AND c.owner_user_id=s.owner_user_id WHERE s.owner_user_id=? AND NOT c.deleting ";
    private static final String MESSAGE="""
             FROM chat_messages m JOIN chat_sessions s ON s.id=m.session_id AND s.owner_user_id=m.owner_user_id
             JOIN knowledge_collections c ON c.id=s.collection_id AND c.owner_user_id=s.owner_user_id
             LEFT JOIN message_feedback f ON f.message_id=m.id AND f.owner_user_id=m.owner_user_id
             WHERE m.owner_user_id=? AND NOT c.deleting
            """;
    private static final String MESSAGE_FIELDS="m.*,f.rating,f.reason,f.updated_at AS feedback_at";
    private final RowMapper<Session> session=(rs,i)->new Session(rs.getObject("id",UUID.class),rs.getObject("collection_id",UUID.class),
            rs.getString("collection_name"),rs.getString("title"),rs.getObject("pending_request")!=null,rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant());
    public ChatRepository(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}
    private Answer decode(String value){try{return value==null?null:json.readValue(value,Answer.class);}catch(JsonProcessingException e){throw new IllegalStateException("Stored answer is unavailable");}}
    public String encode(Answer value){try{return json.writeValueAsString(value);}catch(JsonProcessingException e){throw new IllegalStateException("Unable to save answer");}}
    private RowMapper<Message> message(){return (rs,i)->new Message(rs.getObject("id",UUID.class),rs.getObject("session_id",UUID.class),rs.getObject("client_request_id",UUID.class),
            rs.getLong("sequence"),rs.getString("role"),rs.getString("status"),rs.getString("content"),decode(rs.getString("answer")),rs.getString("failure_code"),
            rs.getObject("rating")==null?null:new Feedback(rs.getInt("rating"),rs.getString("reason"),rs.getTimestamp("feedback_at").toInstant()),rs.getTimestamp("created_at").toInstant());}
    public void lockCollection(UUID owner,UUID collection){if(jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting FOR SHARE",collection,owner).isEmpty())throw ApiException.notFound();}
    public void lockOwner(UUID owner){jdbc.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE",owner);}
    public Session get(UUID owner,UUID id){return jdbc.query("SELECT s.*,c.name AS collection_name"+SCOPE+" AND s.id=?",session,owner,id).stream().findFirst().orElseThrow(ApiException::notFound);}
    public void lock(UUID owner,UUID id){if(jdbc.queryForList("SELECT s.id"+SCOPE+" AND s.id=? FOR UPDATE OF s",owner,id).isEmpty())throw ApiException.notFound();}
    public long count(UUID owner,UUID collection){return jdbc.queryForObject("SELECT count(*)"+SCOPE+(collection==null?"":" AND s.collection_id=?"),Long.class,collection==null?new Object[]{owner}:new Object[]{owner,collection});}
    public List<Session> list(UUID owner,UUID collection,int size,long offset){
        List<Object> args=new ArrayList<>();args.add(owner);if(collection!=null)args.add(collection);args.add(size);args.add(offset);
        return jdbc.query("SELECT s.*,c.name AS collection_name"+SCOPE+(collection==null?"":" AND s.collection_id=?")+" ORDER BY s.updated_at DESC,s.id LIMIT ? OFFSET ?",session,args.toArray());
    }
    public void insert(UUID owner,UUID collection,UUID id,String title){jdbc.update("INSERT INTO chat_sessions(id,owner_user_id,collection_id,title) VALUES (?,?,?,?)",id,owner,collection,title);}
    public void rename(UUID owner,UUID id,String title){jdbc.update("UPDATE chat_sessions SET title=?,updated_at=now() WHERE id=? AND owner_user_id=?",title,id,owner);}
    public void delete(UUID owner,UUID id){jdbc.update("DELETE FROM chat_sessions WHERE id=? AND owner_user_id=?",id,owner);}
    public void recover(UUID owner,UUID id){
        var expired=jdbc.queryForList("SELECT pending_request FROM chat_sessions WHERE id=? AND owner_user_id=? AND lease_until<now() AND pending_request IS NOT NULL",UUID.class,id,owner);
        if(expired.isEmpty())return;
        jdbc.update("UPDATE chat_messages SET status='FAILED',content='This answer was interrupted. Please ask again.',failure_code='TURN_INTERRUPTED' WHERE session_id=? AND owner_user_id=? AND client_request_id=? AND status='PROCESSING'",id,owner,expired.getFirst());
        clearPending(owner,id,expired.getFirst());
    }
    public boolean pending(UUID owner,UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT pending_request IS NOT NULL FROM chat_sessions WHERE id=? AND owner_user_id=?",Boolean.class,id,owner));}
    public List<Message> turn(UUID owner,UUID id,UUID request){return jdbc.query("SELECT "+MESSAGE_FIELDS+MESSAGE+" AND m.session_id=? AND m.client_request_id=? ORDER BY m.sequence",message(),owner,id,request);}
    public long nextSequence(UUID owner,UUID id){return jdbc.queryForObject("SELECT next_sequence FROM chat_sessions WHERE id=? AND owner_user_id=?",Long.class,id,owner);}
    public void reserve(UUID owner,Session chat,Send input,long sequence){
        jdbc.update("UPDATE chat_sessions SET next_sequence=next_sequence+2,pending_request=?,lease_until=now()+interval '5 minutes',updated_at=now() WHERE id=? AND owner_user_id=?",input.clientRequestId(),chat.id(),owner);
        for(String role:List.of("USER","ASSISTANT"))jdbc.update("""
                INSERT INTO chat_messages(id,session_id,owner_user_id,collection_id,client_request_id,sequence,role,status,content)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,UUID.randomUUID(),chat.id(),owner,chat.collectionId(),input.clientRequestId(),sequence+(role.equals("USER")?1:2),role,role.equals("USER")?"COMPLETE":"PROCESSING",role.equals("USER")?input.content():"");
        if(sequence==0 && chat.title().equals("New conversation")) {
            String title=input.content().replaceAll("\\s+"," ");int end=Math.min(80,title.length());if(end<title.length() && Character.isHighSurrogate(title.charAt(end-1)))end--;
            rename(owner,chat.id(),title.substring(0,end));
        }
    }
    public boolean stillPending(UUID owner,UUID id,UUID request){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT pending_request=? AND lease_until>=now() FROM chat_sessions WHERE id=? AND owner_user_id=?",Boolean.class,request,id,owner));}
    public void clearPending(UUID owner,UUID id,UUID request){jdbc.update("UPDATE chat_sessions SET pending_request=null,lease_until=null,updated_at=now() WHERE id=? AND owner_user_id=? AND pending_request=?",id,owner,request);}
    public void complete(UUID owner,UUID id,UUID request,Answer answer){jdbc.update("UPDATE chat_messages SET status='COMPLETE',content=?,answer=?::jsonb WHERE session_id=? AND owner_user_id=? AND client_request_id=? AND role='ASSISTANT' AND status='PROCESSING'",answer.answer(),encode(answer),id,owner,request);}
    public void fail(UUID owner,UUID id,UUID request,String code,String content){jdbc.update("UPDATE chat_messages SET status='FAILED',content=?,failure_code=? WHERE session_id=? AND owner_user_id=? AND client_request_id=? AND role='ASSISTANT' AND status='PROCESSING'",content,code,id,owner,request);clearPending(owner,id,request);}
    public void cite(UUID owner,Session chat,Message message,Answer answer){for(var source:answer.citations())jdbc.update("""
            INSERT INTO chat_citations(message_id,number,owner_user_id,collection_id,document_id,chunk_id,page_start,page_end,excerpt)
            VALUES (?,?,?,?,?,?,?,?,?)
            """,message.id(),source.number(),owner,chat.collectionId(),source.documentId(),source.chunkId(),source.pageStart(),source.pageEnd(),source.excerpt());}
    public List<Message> messages(UUID owner,UUID id,Long before,int size){return jdbc.query("SELECT "+MESSAGE_FIELDS+MESSAGE+" AND m.session_id=?"+(before==null?"":" AND m.sequence<?")+" ORDER BY m.sequence DESC LIMIT ?",message(),before==null?new Object[]{owner,id,size}:new Object[]{owner,id,before,size});}
    public Message lockMessage(UUID owner,UUID id){return jdbc.query("SELECT "+MESSAGE_FIELDS+MESSAGE+" AND m.id=? FOR UPDATE OF m",message(),owner,id).stream().findFirst().orElseThrow(ApiException::notFound);}
    public void feedback(UUID owner,UUID id,FeedbackInput input){jdbc.update("""
            INSERT INTO message_feedback(message_id,owner_user_id,rating,reason) VALUES (?,?,?,?)
            ON CONFLICT(message_id) DO UPDATE SET rating=excluded.rating,reason=excluded.reason,updated_at=now()
            WHERE message_feedback.owner_user_id=excluded.owner_user_id
            """,id,owner,input.rating(),input.reason());}
    public void removeFeedback(UUID owner,UUID id){jdbc.update("DELETE FROM message_feedback WHERE message_id=? AND owner_user_id=?",id,owner);}
}
