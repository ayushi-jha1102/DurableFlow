import { useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { Activity, Cpu, FileCode2, LogOut, Menu, X } from 'lucide-react';
import { useAuth } from '../auth/AuthContext';

export function Layout() {
  const { session, logout } = useAuth();
  const navigate = useNavigate();
  const [menuOpen, setMenuOpen] = useState(false);

  const handleLogout = () => {
    logout();
    navigate('/login');
  };

  const navClass = ({ isActive }: { isActive: boolean }) =>
    `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition ${
      isActive
        ? 'bg-sky-600 text-white'
        : 'text-slate-700 hover:bg-slate-200 dark:text-slate-300 dark:hover:bg-slate-800'
    }`;

  return (
    <div className="min-h-screen flex flex-col">
      <header className="border-b border-slate-200 bg-white dark:border-slate-800 dark:bg-slate-900">
        <div className="mx-auto flex max-w-7xl items-center justify-between px-4 py-3">
          <div className="flex items-center gap-4">
            <button
              type="button"
              aria-label="Toggle navigation"
              onClick={() => setMenuOpen((o) => !o)}
              className="rounded p-1.5 text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800 md:hidden"
            >
              {menuOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
            </button>
            <Link to="/executions" className="text-lg font-bold tracking-tight text-sky-600 dark:text-sky-400">
              DurableFlow
            </Link>
            <nav className="hidden md:flex items-center gap-1" aria-label="Main navigation">
              <NavLink to="/executions" className={navClass}>
                <Activity className="h-4 w-4" aria-hidden="true" />
                Executions
              </NavLink>
              <NavLink to="/definitions" className={navClass}>
                <FileCode2 className="h-4 w-4" aria-hidden="true" />
                Definitions
              </NavLink>
              <NavLink to="/cluster" className={navClass}>
                <Cpu className="h-4 w-4" aria-hidden="true" />
                Cluster
              </NavLink>
            </nav>
          </div>

          {session && (
            <div className="flex items-center gap-3 text-xs">
              <span className="hidden sm:inline-flex items-center gap-1.5 rounded-full border border-slate-300 px-2.5 py-1 dark:border-slate-700">
                <span className="font-semibold">{session.username}</span>
                <span className="text-slate-500">({session.role})</span>
                <span className="rounded bg-slate-200 px-1.5 py-0.5 text-[11px] dark:bg-slate-800">
                  ns: {session.namespace}
                </span>
              </span>
              <button
                type="button"
                onClick={handleLogout}
                className="inline-flex items-center gap-1 rounded-md border border-slate-300 px-2.5 py-1.5 font-medium hover:bg-slate-100 dark:border-slate-700 dark:hover:bg-slate-800"
              >
                <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Logout</span>
              </button>
            </div>
          )}
        </div>

        {menuOpen && (
          <nav className="border-t border-slate-200 px-4 py-2 space-y-1 dark:border-slate-800 md:hidden">
            <NavLink to="/executions" className={navClass} onClick={() => setMenuOpen(false)}>
              <Activity className="h-4 w-4" aria-hidden="true" />
              Executions
            </NavLink>
            <NavLink to="/definitions" className={navClass} onClick={() => setMenuOpen(false)}>
              <FileCode2 className="h-4 w-4" aria-hidden="true" />
              Definitions
            </NavLink>
            <NavLink to="/cluster" className={navClass} onClick={() => setMenuOpen(false)}>
              <Cpu className="h-4 w-4" aria-hidden="true" />
              Cluster
            </NavLink>
          </nav>
        )}
      </header>

      <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-6">
        <Outlet />
      </main>
    </div>
  );
}
