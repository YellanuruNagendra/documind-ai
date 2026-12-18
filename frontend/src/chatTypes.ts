export interface Citation { number: number; sourceId: string; documentId: string; documentName: string; chunkId: string; pageStart: number; pageEnd: number; pageKind: 'ORIGINAL_PDF' | 'TEXT_PREVIEW'; excerpt: string }
export interface Answer { status: 'ANSWERED' | 'ABSTAINED'; answer: string; citations: Citation[]; reason?: string; developmentMode: boolean; llmProvider?: string; llmModel?: string; embeddingProvider?: string }
export interface ChatSession { id: string; collectionId: string; collectionName: string; title: string; processing: boolean; createdAt: string; updatedAt: string }
export interface Feedback { rating: number; reason: string; updatedAt: string }
export interface ChatMessage { id: string; sessionId: string; clientRequestId: string; sequence: number; role: 'USER' | 'ASSISTANT'; status: 'COMPLETE' | 'PROCESSING' | 'FAILED' | 'SOURCE_REMOVED'; content: string; answer: Answer | null; failureCode: string | null; feedback: Feedback | null; createdAt: string }
export interface MessagePage { items: ChatMessage[]; nextBefore: number | null; hasMore: boolean }
