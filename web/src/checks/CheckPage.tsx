import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { useSearchParams } from 'react-router';
import { type Consistency, useSchema } from '../api/queries';
import { useConsole, useTitle } from '../app/console';
import { SAMPLE_QUESTION } from '../app/sample';
import { parseSet } from '../model/names';
import { findMember } from '../model/schema';
import { Message } from '../ui/Message';
import { Answer } from './Answer';
import { QuestionForm } from './QuestionForm';
import type { Question } from './words';
import { WhoCan } from './WhoCan';

export function CheckPage() {
  const { sample } = useConsole();
  const queries = useQueryClient();
  const [query, setQuery] = useSearchParams();
  const { data: schema, types } = useSchema();
  const [consistency, setConsistency] = useState<Consistency>({ mode: 'FULL' });
  const [asked, setAsked] = useState(0);
  const region = useRef<HTMLDivElement>(null);
  const [held, setHeld] = useState<number | undefined>(undefined);
  const [settled, setSettled] = useState(false);

  const question = fromAddress(query) ?? (sample ? SAMPLE_QUESTION : null);
  // The answer already says what does not fit the schema, so the list does not repeat it.
  const known =
    question !== null &&
    (types.length === 0 || findMember(types, parseSet(question.resource).object.type, question.permission));
  const key = question ? `${question.subject} ${question.permission} ${question.resource}` : '';
  useTitle(question ? `Can ${question.subject} ${question.permission} ${question.resource}?` : 'Check');

  const ask = (next: Question, mode: Consistency = consistency) => {
    // The place of the old answer stays until the new one is there, so the list below does not jump.
    setHeld(region.current?.offsetHeight);
    setConsistency(mode);
    setAsked(asked + 1);
    // The list below should not be older than the answer above it.
    void queries.invalidateQueries({ queryKey: ['subjects'] });
    setQuery({ ...next }, { replace: key === `${next.subject} ${next.permission} ${next.resource}` });
  };

  return (
    <>
      <QuestionForm key={key} question={question} consistency={consistency} types={types} onAsk={ask} />
      {question ? (
        <>
          <div ref={region} style={{ minHeight: held }} className="answer-place">
            <Answer
              key={`${key} ${asked}`}
              question={question}
              consistency={consistency}
              asked={asked}
              schema={{ types, version: schema?.version ?? 0 }}
              onAsk={(subject) => {
                ask({ ...question, subject });
              }}
              onSettled={() => {
                setHeld(undefined);
                setSettled(true);
              }}
            />
          </div>
          {settled && known && (
            <WhoCan
              key={`${question.resource} ${question.permission}`}
              question={question}
              types={types}
              onAsk={(subject) => {
                ask({ ...question, subject });
              }}
            />
          )}
        </>
      ) : (
        <div style={{ marginTop: '2rem' }}>
          <Message title="Ask who may do what" heading="h1">
            <p className="lead">
              Name a subject and a resource. The answer comes with the relationships that lead to it.
            </p>
          </Message>
        </div>
      )}
    </>
  );
}

function fromAddress(query: URLSearchParams): Question | null {
  const [subject, permission, resource] = ['subject', 'permission', 'resource'].map(
    (name) => query.get(name) ?? '',
  );
  return subject && permission && resource ? { subject, permission, resource } : null;
}
