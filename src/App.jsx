import { lazy, Suspense } from 'react';
import { Routes, Route, Navigate } from 'react-router-dom';
import { MotionConfig } from 'framer-motion';
import { useAuth } from './hooks/useAuth';
import { GameSocketProvider } from './context/GameSocketContext';
import ErrorBoundary from './components/common/ErrorBoundary';
import RoomLoading from './components/game/RoomLoading';

// Every page is its own chunk, loaded when first visited, so a player opening /join does not
// download the quiz builder, the host screens and so on.
const LandingPage = lazy(() => import('./pages/LandingPage'));
const LoginPage = lazy(() => import('./pages/LoginPage'));
const RegisterPage = lazy(() => import('./pages/RegisterPage'));
const DashboardPage = lazy(() => import('./pages/DashboardPage'));
const QuizBuilderPage = lazy(() => import('./pages/QuizBuilderPage'));
const LibraryPage = lazy(() => import('./pages/LibraryPage'));
const JoinGamePage = lazy(() => import('./pages/JoinGamePage'));
const PlayerLobbyPage = lazy(() => import('./pages/PlayerLobbyPage'));
const PlayerGamePage = lazy(() => import('./pages/PlayerGamePage'));
const HostLobbyPage = lazy(() => import('./pages/HostLobbyPage'));
const HostGamePage = lazy(() => import('./pages/HostGamePage'));
const FinalResultsPage = lazy(() => import('./pages/FinalResultsPage'));

// Protected Route Component for Host Screens
const ProtectedRoute = ({ children }) => {
  const { isAuthenticated } = useAuth();
  return isAuthenticated ? children : <Navigate to="/login" replace />;
};

// `socketFactory` is only passed by tests; in the real app the default socket is used.
function App({ socketFactory }) {
  return (
    <MotionConfig reducedMotion="user">
      <GameSocketProvider socketFactory={socketFactory}>
        <div className="min-h-screen bg-pitch text-chalk font-body">
          <ErrorBoundary>
          <Suspense fallback={<RoomLoading message="Loading…" />}>
          <Routes>
            {/* Public Routes */}
            <Route path="/" element={<LandingPage />} />
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />

            {/* Players: no account, just a PIN and a nickname */}
            <Route path="/join" element={<JoinGamePage />} />
            <Route path="/join/:code" element={<JoinGamePage />} />
            <Route path="/play/:roomCode" element={<PlayerLobbyPage />} />
            <Route path="/play/:roomCode/live" element={<PlayerGamePage />} />
            <Route path="/play/:roomCode/results" element={<FinalResultsPage />} />

            {/* Protected Host Routes */}
            <Route
              path="/dashboard"
              element={
                <ProtectedRoute>
                  <DashboardPage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/library"
              element={
                <ProtectedRoute>
                  <LibraryPage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/quiz/new"
              element={
                <ProtectedRoute>
                  <QuizBuilderPage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/quiz/edit/:id"
              element={
                <ProtectedRoute>
                  <QuizBuilderPage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/host/:roomCode"
              element={
                <ProtectedRoute>
                  <HostLobbyPage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/host/:roomCode/live"
              element={
                <ProtectedRoute>
                  <HostGamePage />
                </ProtectedRoute>
              }
            />
            <Route
              path="/host/:roomCode/results"
              element={
                <ProtectedRoute>
                  <FinalResultsPage />
                </ProtectedRoute>
              }
            />

            {/* Fallback */}
            <Route path="*" element={<Navigate to="/" replace />} />
          </Routes>
          </Suspense>
          </ErrorBoundary>
        </div>
      </GameSocketProvider>
    </MotionConfig>
  );
}

export default App;