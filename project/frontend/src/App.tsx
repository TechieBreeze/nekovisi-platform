import { BrowserRouter, Routes, Route } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Toaster } from 'sonner'
import { Layout } from './components/Layout'
import { Home } from './pages/Home'
import { ToolPage } from './pages/ToolPage'
import { Registration } from './pages/Registration'
import { Templates } from './pages/Templates'
import { OjSettings } from './pages/OjSettings'
import { Accounts } from './pages/Accounts'
import { RoomManagement } from './pages/RoomManagement'
import { ContestList } from './pages/ContestList'
import { ContestDetail } from './pages/ContestDetail'
import { AwardPage } from './pages/AwardPage'
import { LotteryPage } from './pages/LotteryPage'
import { FileManager } from './pages/FileManager'

const queryClient = new QueryClient()

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <Routes>
          <Route element={<Layout />}>
            <Route index element={<Home />} />
            <Route path="tools/:toolId" element={<ToolPage />} />
            <Route path="registration" element={<Registration />} />
            <Route path="registration/:formId" element={<Registration />} />
            <Route path="templates" element={<Templates />} />
            <Route path="accounts" element={<Accounts />} />
            <Route path="rooms" element={<RoomManagement />} />
            <Route path="contests" element={<ContestList />} />
            <Route path="contests/:contestId" element={<ContestDetail />} />
            <Route path="files" element={<FileManager />} />
            <Route path="settings/oj" element={<OjSettings />} />
          </Route>
          {/* 全屏页面（无 Layout） */}
          <Route path="award/:contestId" element={<AwardPage />} />
          <Route path="lottery" element={<LotteryPage />} />
        </Routes>
      </BrowserRouter>
      <Toaster />
    </QueryClientProvider>
  )
}
