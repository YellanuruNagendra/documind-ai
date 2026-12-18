package com.documind.chat;

import java.io.IOException;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;

/** Do not coerce a fractional rating or numeric string into a different vote. */
public class FeedbackRatingDeserializer extends StdDeserializer<Integer> {
    public FeedbackRatingDeserializer(){super(Integer.class);}
    @Override public Integer deserialize(JsonParser parser,DeserializationContext context) throws IOException {
        if(parser.currentToken()!=JsonToken.VALUE_NUMBER_INT)return (Integer)context.handleUnexpectedToken(Integer.class,parser);
        return parser.getIntValue();
    }
}
