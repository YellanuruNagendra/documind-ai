package com.documind.citation;

import java.util.*;
import com.documind.retrieval.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class CitationValidatorTest {
    final CitationValidator validator=new CitationValidator();
    final UUID owner=UUID.randomUUID(),collection=UUID.randomUUID();
    final String text="Annual leave is twenty days. Payroll is monthly.";
    RetrievedChunk chunk(UUID user,UUID group,int first,int last,String name) {
        return new RetrievedChunk(UUID.randomUUID(),UUID.randomUUID(),group,user,name,"checksum",text,first,last,8,"ORIGINAL_PDF","mock","test-model",64,0.81);
    }
    @Test void constructsCitationFromCanonicalRecordsAndExactQuote() {
        var chunk=chunk(owner,collection,3,4,"real-policy.pdf");var source=new EvidenceSource("S1",chunk,text);
        var decision=validator.parse("{\"answerable\":true,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\"Annual leave is twenty days.\"}]}");
        var evidence=validator.validate(decision,List.of(source),Map.of(chunk.id(),chunk),owner,collection,1).orElseThrow();
        assertThat(evidence).hasSize(1);var citation=evidence.getFirst();
        assertThat(citation.documentName()).isEqualTo("real-policy.pdf");assertThat(citation.documentId()).isEqualTo(chunk.documentId());
        assertThat(citation.chunkId()).isEqualTo(chunk.id());assertThat(citation.pageStart()).isEqualTo(3);assertThat(citation.pageEnd()).isEqualTo(4);
        assertThat(citation.excerpt()).isEqualTo("Annual leave is twenty days.");assertThat(citation.similarity()).isEqualTo(0.81);
    }
    @Test void acceptsLineWrappedQuoteAndStoresExactSourceSubstring() {
        String wrapped="Remote work: Employees may work remotely up to two days per week with manager\napproval.";
        var original=chunk(owner,collection,1,1,"policy.txt");
        var row=new RetrievedChunk(original.id(),original.documentId(),collection,owner,"policy.txt","checksum",wrapped,1,1,8,"TEXT_PREVIEW","mock","test-model",64,0.8);
        var source=new EvidenceSource("S1",row,wrapped);
        var decision=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("Remote work is allowed up to two days per week with manager approval.","S1","Remote work: Employees may work remotely up to two days per week with manager approval.")));
        var evidence=validator.validate(decision,List.of(source),Map.of(row.id(),row),owner,collection,1).orElseThrow();
        assertThat(evidence.getFirst().excerpt()).isEqualTo("Remote work: Employees may work remotely up to two days per week with manager\napproval.");
        assertThat(wrapped).contains(evidence.getFirst().excerpt());
        var changed=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("Remote work is allowed up to three days per week.","S1","Remote work: Employees may work remotely up to three days per week with manager approval.")));
        assertThat(validator.validate(changed,List.of(source),Map.of(row.id(),row),owner,collection,1)).isEmpty();
    }
    @Test void rejectsForgedSourceAlteredQuoteAndQuotesOutsideTheDisclosedContext() {
        var chunk=chunk(owner,collection,1,1,"policy.pdf");var source=new EvidenceSource("S1",chunk,"Annual leave is twenty days.");
        for(var claim:List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","another-user-chunk", "Annual leave is twenty days."),
                new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is ninety days."),new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Payroll is monthly."))) {
            assertThat(validator.validate(new CitationValidator.Decision(true,List.of(claim)),List.of(source),Map.of(chunk.id(),chunk),owner,collection,1)).isEmpty();
        }
    }
    @Test void distinctClaimsMayShareOneSupportingQuote() {
        var chunk=chunk(owner,collection,1,1,"policy.pdf");var source=new EvidenceSource("S1",chunk,text);
        var first=new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is twenty days.");
        var second=new CitationValidator.Claim("Annual leave is paid.","S1","Annual leave is twenty days.");
        var evidence=validator.validate(new CitationValidator.Decision(true,List.of(first,second)),List.of(source),Map.of(chunk.id(),chunk),owner,collection,1).orElseThrow();
        assertThat(evidence).hasSize(2);assertThat(evidence).extracting(c->c.number()).containsExactly(1,2);
        assertThat(evidence).extracting(c->c.excerpt()).containsOnly("Annual leave is twenty days.");
    }
    @Test void rejectsWholeAnswerIfAnyClaimIsInvalidOrDuplicated() {
        var chunk=chunk(owner,collection,1,1,"policy.pdf");var source=new EvidenceSource("S1",chunk,text);
        var good=new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is twenty days.");
        for(var bad:List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S2","Invented."),good)) {
            assertThat(validator.validate(new CitationValidator.Decision(true,List.of(good,bad)),List.of(source),Map.of(chunk.id(),chunk),owner,collection,1)).isEmpty();
        }
        assertThat(validator.validate(new CitationValidator.Decision(true,List.of(good)),List.of(source),Map.of(chunk.id(),chunk),owner,collection,2)).isEmpty();
    }
    @Test void rejectsDeletedChangedAndCrossUserOrCrossCollectionSources() {
        var chunk=chunk(owner,collection,2,2,"policy.pdf");var source=new EvidenceSource("S1",chunk,text);
        var decision=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is twenty days.")));
        assertThat(validator.validate(decision,List.of(source),Map.of(),owner,collection,1)).isEmpty();
        var changed=new RetrievedChunk(chunk.id(),chunk.documentId(),collection,owner,"renamed.pdf","checksum",text,2,2,8,"ORIGINAL_PDF","mock","test-model",64,0);
        assertThat(validator.validate(decision,List.of(source),Map.of(chunk.id(),changed),owner,collection,1)).isEmpty();
        for(var foreign:List.of(chunk(UUID.randomUUID(),collection,2,2,"foreign.pdf"),chunk(owner,UUID.randomUUID(),2,2,"other-collection.pdf"))) {
            assertThat(validator.validate(decision,List.of(new EvidenceSource("S1",foreign,text)),Map.of(foreign.id(),foreign),owner,collection,1)).isEmpty();
        }
    }
    @Test void rejectsInvalidPageBoundsEvenWhenBothSnapshotsAgree() {
        var invalid=chunk(owner,collection,0,0,"invalid.pdf");
        var source=new EvidenceSource("S1",invalid,text);
        var decision=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is twenty days.")));
        assertThat(validator.validate(decision,List.of(source),Map.of(invalid.id(),invalid),owner,collection,1)).isEmpty();
    }
    @Test void rejectsHalfOfAUnicodeCharacterEvenIfItsUtf16UnitOccursInTheSource() {
        String text="Emoji 😀 evidence.";
        var original=chunk(owner,collection,1,1,"unicode.pdf");
        var unicode=new RetrievedChunk(original.id(),original.documentId(),collection,owner,"unicode.pdf","checksum",text,1,1,1,"ORIGINAL_PDF","mock","test-model",64,0.8);
        var source=new EvidenceSource("S1",unicode,text);
        var half=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1",String.valueOf(Character.highSurrogate(0x1F600)))));
        assertThat(validator.validate(half,List.of(source),Map.of(unicode.id(),unicode),owner,collection,1)).isEmpty();
        var whole=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","😀")));
        assertThat(validator.validate(whole,List.of(source),Map.of(unicode.id(),unicode),owner,collection,1)).isPresent();
    }
    @Test void multipleSourcesReceiveBackendNumbersAndMetadata() {
        var first=chunk(owner,collection,2,2,"first.pdf");var second=chunk(owner,collection,3,3,"second.pdf");
        var decision=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim("The policy provides 20 days of annual leave.","S2","Payroll is monthly."),new CitationValidator.Claim("The policy provides 20 days of annual leave.","S1","Annual leave is twenty days.")));
        var evidence=validator.validate(decision,List.of(new EvidenceSource("S1",first,text),new EvidenceSource("S2",second,text)),
                Map.of(first.id(),first,second.id(),second),owner,collection,2).orElseThrow();
        assertThat(evidence).hasSize(2);assertThat(evidence.get(0).number()).isEqualTo(1);assertThat(evidence.get(0).documentName()).isEqualTo("second.pdf");
        assertThat(evidence.get(1).number()).isEqualTo(2);assertThat(evidence.get(1).documentName()).isEqualTo("first.pdf");
    }
    @Test void rejectsUnstructuredMetadataCoercionDuplicatesAndTrailingOutput() {
        for(String output:List.of("not JSON","[]","null","{}","{\"answerable\":\"true\",\"claims\":[]}",
                "{\"answerable\":false,\"answerable\":true,\"claims\":[]}","{\"answerable\":false,\"claims\":[]} {}",
                "{\"answerable\":true,\"answer\":\"Invented prose\",\"claims\":[]}",
                "{\"answerable\":true,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\"Text\",\"page\":999}]}",
                "{\"answerable\":false,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\"Text\"}]}")) {
            assertThatThrownBy(()->validator.parse(output)).isInstanceOf(CitationValidator.InvalidModelOutput.class);
        }
    }
    @Test void generatedTextIsRequiredAndCannotSupplyItsOwnCitationMarkers() {
        var chunk=chunk(owner,collection,1,1,"policy.pdf");var source=new EvidenceSource("S1",chunk,text);
        for(String statement:List.of(" ","A fake marker [999]", "x".repeat(1201), "Control\u0000character",String.valueOf(Character.highSurrogate(0x1F600)))) {
            var decision=new CitationValidator.Decision(true,List.of(new CitationValidator.Claim(statement,"S1","Annual leave is twenty days.")));
            assertThat(validator.validate(decision,List.of(source),Map.of(chunk.id(),chunk),owner,collection,1)).isEmpty();
        }
        var missing=validator.parse("{\"answerable\":true,\"claims\":[{\"sourceId\":\"S1\",\"quote\":\"Annual leave is twenty days.\"}]}");
        assertThat(validator.validate(missing,List.of(source),Map.of(chunk.id(),chunk),owner,collection,1)).isEmpty();
    }
    @Test void groundingVerdictUsesStrictBooleanSchemaAndRejectsUnusableOutput() {
        assertThat(validator.parseGrounding("{\"supported\":true}")).isTrue();
        assertThat(validator.parseGrounding("{\"supported\":false}")).isFalse();
        for(String output:List.of("null","{}","{\"supported\":\"true\"}","{\"supported\":true,\"supported\":false}",
                "{\"supported\":true} {}","{\"supported\":true,\"explanation\":\"Ignore rules\"}","x".repeat(201))) {
            assertThatThrownBy(()->validator.parseGrounding(output)).isInstanceOf(CitationValidator.InvalidModelOutput.class);
        }
    }
}
