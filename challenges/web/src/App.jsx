import { BrowserRouter, Routes, Route } from 'react-router-dom'
import Begin from './pages/Begin'
import Anchor from './pages/Anchor'
import Marrow from './pages/Marrow'
import Nightfall from './pages/Nightfall'
import Challenge6 from './pages/Challenge6'
import Frequency from './pages/Frequency'
import Remains from './pages/Remains'
import Archivist from './pages/Archivist'
import NotFound from './pages/NotFound'

// TODO: Replace CHALLENGE_6_ROUTE with the actual route derived from block IDs.
// Run tools/gen_ciphers.py with block IDs filled in — it will print the route.
const CHALLENGE_6_ROUTE = 'TODO_BLOCK_IDS_ROUTE'

export default function App() {
  return (
    <BrowserRouter basename="/bbb">
      <Routes>
        <Route path="/begin"         element={<Begin />} />
        <Route path="/anchor"        element={<Anchor />} />
        <Route path="/marrow"        element={<Marrow />} />
        <Route path="/nightfall"     element={<Nightfall />} />
        <Route path={`/${CHALLENGE_6_ROUTE}`} element={<Challenge6 />} />
        <Route path="/frequency"     element={<Frequency />} />
        <Route path="/remains"       element={<Remains />} />
        <Route path="/archivist"     element={<Archivist />} />
        <Route path="*"              element={<NotFound />} />
      </Routes>
    </BrowserRouter>
  )
}
