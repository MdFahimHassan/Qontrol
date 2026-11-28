import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useRoomSession } from '../hooks/useGameSocket';
import { play } from '../utils/sound';
import { TYPE_ANSWER } from '../utils/questionTypes';
import Navbar from '../components/layout/Navbar';
import PageContainer from '../components/layout/PageContainer';
import QuestionCard from '../components/game/QuestionCard';
import AnswerButton from '../components/game/AnswerButton';
import CountdownRing from '../components/game/CountdownRing';
import Leaderboard from '../components/game/Leaderboard';
import TeamBoard from '../components/game/TeamBoard';
import TypedReveal from '../components/game/TypedReveal';
import PausedBanner from '../components/game/PausedBanner';
import GameError from '../components/game/GameError';
import RoomLoading from '../components/game/RoomLoading';
import Button from '../components/common/Button';
import ConfirmModal from '../components/common/ConfirmModal';
import { percent } from '../utils/scoring';

// The big-screen view: question + timer while players answer, then the
// correct answer, how everyone voted, and the top of the leaderboard.
// The host can pause the clock or skip a question while it is open.
export default function HostGamePage() {
  const { roomCode } = useParams();
  const game = useRoomSession('HOST', roomCode);
  const { phase, question, reveal, answerCount, clockOffset, paused } = game;
  const [confirmSkip, setConfirmSkip] = useState(false);

  const questionIndex = question?.questionIndex;
  useEffect(() => {
    if (phase === 'QUESTION') play('start');
  }, [phase, questionIndex]);
  useEffect(() => {
    if (phase === 'REVEAL') play('reveal');
  }, [phase, questionIndex]);

  if (!game.ready || !question) return <RoomLoading message="Loading the question…" />;

  const typed = question.type === TYPE_ANSWER;
  const teamMode = game.teamCount >= 2;
  const answered = answerCount?.answered ?? 0;
  const totalPlayers = answerCount?.totalPlayers || game.playerCount;
  const revealing = phase === 'REVEAL' && reveal;
  const votes = revealing && !typed ? reveal.optionCounts.reduce((a, b) => a + b, 0) : 0;
  const isLast = questionIndex === question.totalQuestions - 1;

  const skip = () => {
    setConfirmSkip(false);
    game.skipQuestion();
  };

  return (
    <div className="min-h-[100dvh] flex flex-col bg-pitch text-chalk">
      <Navbar roomCode={roomCode} connection={game.connection} />
      <PageContainer width="xl">
        <GameError error={game.fatal ? null : game.error} onDismiss={game.clearError} />

        {!revealing ? (
          <>
            {paused && (
              <div className="mb-4">
                <PausedBanner>Paused. Players can't answer until you resume.</PausedBanner>
              </div>
            )}
            <div className="flex items-start justify-between gap-6">
              <QuestionCard question={question} size="lg" className="flex-1" />
              <CountdownRing
                endsAtMs={question.endsAtMs}
                offsetMs={clockOffset}
                totalSeconds={question.timeLimitSeconds}
                size={128}
                tick={!paused}
                frozenMs={paused ? paused.remainingMs : null}
              />
            </div>

            <div className="mt-6 flex flex-wrap items-center justify-between gap-4">
              <div className="min-w-[14rem]">
                <p className="font-doodle text-xl text-chalk">
                  {answered} of {totalPlayers} answered
                </p>
                <div className="mt-2 h-2 rounded-full bg-turf-light overflow-hidden" aria-hidden="true">
                  <div
                    className="h-full bg-cyan"
                    style={{ width: `${percent(answered, totalPlayers)}%`, transition: 'width 300ms' }}
                  />
                </div>
              </div>
              <div className="flex flex-wrap gap-2">
                <Button
                  variant={paused ? 'primary' : 'ghost'}
                  size="sm"
                  onClick={paused ? game.resumeGame : game.pauseGame}
                >
                  {paused ? 'Resume' : 'Pause'}
                </Button>
                <Button variant="ghost" size="sm" onClick={() => setConfirmSkip(true)}>
                  Skip question
                </Button>
                <Button variant="ghost" size="sm" onClick={game.revealNow}>
                  Show answer now
                </Button>
              </div>
            </div>

            {typed ? (
              <p className="mt-8 font-doodle text-2xl text-chalk-dim text-center">
                Players are typing their answers…
              </p>
            ) : (
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 mt-6">
                {question.options.map((o) => (
                  <AnswerButton key={o.index} index={o.index} text={o.text} size="lg" />
                ))}
              </div>
            )}
          </>
        ) : (
          <div className="grid gap-8 lg:grid-cols-[1fr_24rem] items-start">
            <section>
              <QuestionCard question={question} />
              {typed ? (
                <div className="mt-6">
                  <TypedReveal reveal={reveal} totalPlayers={totalPlayers} size="lg" />
                </div>
              ) : (
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4 mt-6">
                  {question.options.map((o) => (
                    <AnswerButton
                      key={o.index}
                      index={o.index}
                      text={o.text}
                      size="lg"
                      state={o.index === reveal.correctOptionIndex ? 'correct' : 'dimmed'}
                      count={reveal.optionCounts[o.index]}
                      total={votes}
                    />
                  ))}
                </div>
              )}
            </section>

            <aside>
              {teamMode && (
                <>
                  <h2 className="font-display font-bold text-xl mb-4">Teams</h2>
                  <TeamBoard teams={reveal.teams} className="mb-8" />
                </>
              )}
              <h2 className="font-display font-bold text-xl mb-4">Top players</h2>
              <Leaderboard key={reveal.questionIndex} entries={reveal.leaderboard} animateFromPrevious />
              <Button size="lg" className="w-full mt-6" onClick={game.nextQuestion}>
                {reveal.last ? 'See final results' : 'Next question'}
              </Button>
            </aside>
          </div>
        )}
      </PageContainer>

      <ConfirmModal
        open={confirmSkip}
        title="Skip this question?"
        message={
          isLast
            ? 'Nobody scores on it, and the game goes straight to the final results.'
            : 'Nobody scores on it, and the next question starts right away.'
        }
        confirmLabel="Skip question"
        cancelLabel="Keep going"
        danger={false}
        onConfirm={skip}
        onCancel={() => setConfirmSkip(false)}
      />
    </div>
  );
}