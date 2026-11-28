import { useState, useEffect } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { quizService } from '../services/quizService';
import QuestionEditor, { IMAGE_URL_PATTERN } from '../components/quiz-builder/QuestionEditor';
import { newQuestion, questionProblem, typeOf } from '../utils/questionTypes';
import { describeError } from '../utils/errors';
import DoodleBackground from '../components/common/DoodleBackground';
import CursorTrail from '../components/common/CursorTrail';
import Input from '../components/common/Input';
import Button from '../components/common/Button';

export default function QuizBuilderPage() {
  const { id } = useParams();
  const navigate = useNavigate();

  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [questions, setQuestions] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (id) {
      quizService
        .getQuizById(id)
        .then((data) => {
          setTitle(data.title);
          setDescription(data.description || '');
          setQuestions(data.questions || []);
        })
        .catch(() => setError('Failed to fetch quiz details.'));
    }
  }, [id]);

  const handleAddQuestion = () => {
    setQuestions([...questions, newQuestion()]);
  };

  const handleQuestionChange = (index, field, value) => {
    setQuestions((prev) =>
      prev.map((q, i) => (i === index ? { ...q, [field]: value } : q))
    );
  };

  const handleRemoveQuestion = (index) => {
    setQuestions(questions.filter((_, i) => i !== index));
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');

    if (questions.length === 0) {
      setError('Please add at least one question.');
      return;
    }

    for (let i = 0; i < questions.length; i++) {
      const problem = questionProblem(questions[i], i + 1, IMAGE_URL_PATTERN);
      if (problem) {
        setError(problem);
        return;
      }
    }

    setLoading(true);
    // Send no image at all rather than an empty string when the field was left blank.
    const quizPayload = {
      title,
      description,
      questions: questions.map((q) => ({
        ...q,
        type: typeOf(q),
        imageUrl: (q.imageUrl || '').trim() || null,
      })),
    };

    try {
      if (id) {
        await quizService.updateQuiz(id, quizPayload);
      } else {
        await quizService.createQuiz(quizPayload);
      }
      navigate('/dashboard');
    } catch (err) {
      setError(describeError(err, 'Error saving quiz. Please try again.'));
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="relative min-h-screen bg-pitch p-6 text-chalk overflow-hidden">
      <DoodleBackground variant="sparse" />
      <CursorTrail />
      <div className="relative z-10 max-w-4xl mx-auto">
        <h1 className="font-display font-bold text-3xl mb-6">
          {id ? 'EDIT QUIZ' : 'CREATE NEW QUIZ'}
        </h1>

        {error && (
          <div className="p-3 mb-4 text-sm text-coral bg-coral/10 border border-coral/30 rounded-lg">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-6">
          <div className="p-6 bg-turf rounded-xl border border-turf-light space-y-4">
            <Input
              label="Quiz Title"
              required
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="General Knowledge Master Quiz"
            />

            <Input
              as="textarea"
              label="Description"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Briefly describe your quiz..."
            />
          </div>

          <div>
            <h3 className="font-display font-bold text-xl mb-4">QUESTIONS</h3>
            {questions.map((q, index) => (
              <QuestionEditor
                key={index}
                qIndex={index}
                total={questions.length}
                question={q}
                onChange={handleQuestionChange}
                onRemove={handleRemoveQuestion}
              />
            ))}

            <Button
              type="button"
              variant="dashed"
              onClick={handleAddQuestion}
              className="w-full"
            >
              + Add Question
            </Button>
          </div>

          <div className="flex gap-4">
            <Button type="submit" loading={loading} className="flex-1">
              {loading ? 'SAVING…' : id ? 'UPDATE QUIZ' : 'SAVE QUIZ'}
            </Button>
            <Button type="button" variant="ghost" onClick={() => navigate('/dashboard')}>
              Cancel
            </Button>
          </div>
        </form>
      </div>
    </div>
  );
}