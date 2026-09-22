export interface FileNode {
  name: string
  path: string
  is_dir: boolean
  size: number | null
  children: FileNode[] | null
}
