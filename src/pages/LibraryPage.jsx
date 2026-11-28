import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { quizService } from '../services/quizService';
import { gameService } from '../services/gameService';
import { unlockAudio } from '../utils/sound';
import { useAuth } from '../hooks/useAuth';
import { describeError } from '../utils/errors';
import DoodleBackground from '../components/common/DoodleBackground';
import LoadingSpinner from '../components/common/LoadingSpinner';
import HostOptionsModal from '../components/dashboard/HostOptionsModal';
import Input from '../components/common/Input';
import Button from '../components/common/Button';

const PAGE_SIZE = 12;

// Quizzes other hosts have published. Players never see answers here; a host
// copies one into their own account (private) and can edit or host the copy.
export default function LibraryPage() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [search, setSearch] = useState('');
  const [query, setQuery] = useState('');
  const [page, setPage] = useState(0);
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [busyId, setBusyId] = useState(null);
  const [hostFor, setHostFor] = useState(null);

  // Wait for a pause in typing before asking the server.
  useEffect(() => {
    const t = setTimeout(() => {
      setQuery(search.trim());
      setPage(0);
    }, 300);
    return () => clearTimeout(t);
  }, [search]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError('');
    quizService
      .getPublicQuizzes({ search: query, page, size: PAGE_SIZE })
      .then((res) => !cancelled && setData(res))
      .catch((err) => !cancelled && setError(describeError(err, 'Could not load the library.')))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [query, page]);

  const copy = async (quiz) => {
    setNotice('');
    setBusyId(quiz.id);
    try {
      await quizService.copyQuiz(quiz.id);
      navigate('/dashboard', { state: { notice: `Copied "${quiz.title}" to your quizzes.` } });
    } catch (err) {
      setNotice(describeError(err, 'Could not copy that quiz.'));
      setBusyId(null);
    }
  };

  const copyAndHost = async (teams) => {
    const quiz = hostFor;
    setNotice('');
    setBusyId(quiz.id);
    unlockAudio();
    try {
      const copied = await quizService.copyQuiz(quiz.id);
      const { roomCode } = await gameService.createGame(copied.id, teams);
      navigate(`/host/${roomCode}`);
    } catch (err) {
      setNotice(describeError(err, 'Could not start a game with that quiz.'));
      setBusyId(null);
      setHostFor(null);
    }
  };

  const items = data?.items ?? [];

  return (
    <div className="relative min-h-screen bg-pitch p-6 text-chalk overflow-hidden">
      <DoodleBackground variant="sparse" />
      <header className="relative z-10 max-w-5xl mx-auto flex flex-wrap justify-between items-center gap-4 pb-6 border-b border-turf-light">
        <div>
          <h1 className="font-display font-bold text-3xl">QUIZ LIBRARY</h1>
          <p className="font-doodle text-lg text-chalk-dim">Quizzes shared by other hosts</p>
        </div>
        <Button to="/dashboard" variant="ghost" size="sm">
          Back to dashboard
        </Button>
      </header>

      <main className="relative z-10 max-w-5xl mx-auto mt-8">
        <Input
          label="Search the library"
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Title or topic"
          className="max-w-md mb-6"
        />

        {notice && (
          <p role="alert" className="mb-6 rounded-lg border border-amber/30 bg-amber/10 px-4 py-3 text-sm text-amber">
            {notice}
          </p>
        )}

        {loading && !data ? (
          <div className="flex items-center gap-2 text-chalk-dim font-mono text-sm py-8">
            <LoadingSpinner size={18} />
            Loading library…
          </div>
        ) : error ? (
          <p role="alert" className="text-coral">
            {error}
          </p>
        ) : items.length === 0 ? (
          <p className="font-doodle text-lg text-chalk-dim py-12 text-center">
            {query ? `Nothing matches "${query}".` : 'No public quizzes yet. Publish one of yours from the dashboard.'}
          </p>
        ) : (
          <>
            <ul
              className={`grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-6 ${loading ? 'opacity-60' : ''}`}
              aria-busy={loading}
            >
              {items.map((quiz) => {
                const mine = quiz.authorUsername === user?.username;
                return (
                  <li
                    key={quiz.id}
                    className="p-6 bg-turf rounded-xl border border-turf-light flex flex-col justify-between"
                  >
                    <div>
                      <h2 className="font-display font-bold text-xl mb-1">{quiz.title}</h2>
                      <p className="font-mono text-xs text-chalk-dim mb-3">
                        by {quiz.authorUsername}
                        {mine && ' (you)'} · {quiz.questionCount}{' '}
                        {quiz.questionCount === 1 ? 'question' : 'questions'}
                      </p>
                      <p className="text-chalk-dim text-sm line-clamp-3">
                        {quiz.description || 'No description provided.'}
                      </p>
                    </div>
                    {mine ? (
                      <p className="mt-4 pt-4 border-t border-turf-light text-sm text-chalk-dim">
                        This is your quiz.
                      </p>
                    ) : (
                      <div className="flex gap-2 mt-4 pt-4 border-t border-turf-light">
                        <Button
                          size="sm"
                          className="flex-1"
                          loading={busyId === quiz.id}
                          onClick={() => setHostFor(quiz)}
                        >
                          Copy &amp; host
                        </Button>
                        <Button
                          variant="ghost"
                          size="sm"
                          disabled={busyId !== null}
                          onClick={() => copy(quiz)}
                        >
                          Copy
                        </Button>
                      </div>
                    )}
                  </li>
                );
              })}
            </ul>

            {data.totalPages > 1 && (
              <nav className="flex items-center justify-center gap-4 mt-8" aria-label="Pages">
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={page === 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <span className="font-mono text-sm text-chalk-dim">
                  Page {page + 1} of {data.totalPages}
                </span>
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={page + 1 >= data.totalPages}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </nav>
            )}
          </>
        )}
      </main>

      <HostOptionsModal
        open={hostFor !== null}
        quizTitle={hostFor?.title}
        busy={busyId !== null}
        onStart={copyAndHost}
        onCancel={() => setHostFor(null)}
      />
    </div>
  );
}