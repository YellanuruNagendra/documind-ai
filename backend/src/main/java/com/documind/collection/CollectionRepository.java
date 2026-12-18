package com.documind.collection;

import java.util.*;
import com.documind.collection.CollectionDtos.*;
import com.documind.collection.CollectionDtos.Collection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class CollectionRepository {
    private static final RowMapper<Collection> ROW=(rs,i)->new Collection(rs.getObject("id",UUID.class),rs.getString("name"),
            rs.getString("description"),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant());
    private final JdbcTemplate jdbc;
    public CollectionRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public List<Collection> list(UUID owner,int limit,long offset) {
        return jdbc.query("SELECT * FROM knowledge_collections WHERE owner_user_id=? AND NOT deleting ORDER BY created_at DESC,id LIMIT ? OFFSET ?",ROW,owner,limit,offset);
    }
    public long count(UUID owner) { return jdbc.queryForObject("SELECT count(*) FROM knowledge_collections WHERE owner_user_id=? AND NOT deleting",Long.class,owner); }
    public Optional<Collection> find(UUID id,UUID owner) {
        return jdbc.query("SELECT * FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting",ROW,id,owner).stream().findFirst();
    }
    public void insert(UUID id,UUID owner,Input input) {
        jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name,description) VALUES (?,?,?,?)",id,owner,input.name(),input.description());
    }
    public int update(UUID id,UUID owner,Input input) {
        return jdbc.update("UPDATE knowledge_collections SET name=?,description=?,updated_at=now() WHERE id=? AND owner_user_id=? AND NOT deleting",input.name(),input.description(),id,owner);
    }
    public int delete(UUID id,UUID owner) { return jdbc.update("DELETE FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting",id,owner); }
}
