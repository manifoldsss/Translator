# 把当前项目推送到 GitHub
#
# 用法（任选其一）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File .\push.ps1
#   .\push.ps1                      # 需先执行 Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
#   .\push.ps1 -Owner manifoldsss -Repo Translator
#
# 前提：1) 已安装 Git for Windows；2) 本机公钥已加到 GitHub；
#       3) 远端仓库已存在（新建时不要勾 README，保持空仓库最好推）

param(
    [string]$Owner = 'manifoldsss',
    [string]$Repo  = 'Translator'
)

$ErrorActionPreference = 'Continue'
Set-Location $PSScriptRoot

# 1. 找 git
$git = (Get-Command git -ErrorAction SilentlyContinue).Source
if (-not $git) {
    foreach ($p in @(
            'C:\Program Files\Git\cmd\git.exe',
            'C:\Program Files (x86)\Git\cmd\git.exe',
            "$env:LOCALAPPDATA\Programs\Git\cmd\git.exe")) {
        if (Test-Path $p) { $git = $p; break }
    }
}
if (-not $git) {
    Write-Host '未找到 git。先安装：' -ForegroundColor Yellow
    Write-Host '  winget install --id Git.Git -e --source winget'
    exit 1
}
Write-Host "git: $git"

# 2. 远端：本机 22 端口被代理占用，走 github 的 ssh 443 入口
$remote = "ssh://git@ssh.github.com:443/${Owner}/${Repo}.git"
Write-Host "remote: $remote"
& $git remote remove origin 2>$null | Out-Null
& $git remote add origin $remote

# 3. 提交（身份用 -c 传入，不依赖全局配置）
& $git add -A
& $git -c "user.name=${Owner}" -c "user.email=${Owner}@users.noreply.github.com" commit -m 'Fix: move resize handle to top-left; harden passage extraction with tree dump'
if ($LASTEXITCODE -ne 0) { Write-Host '没有新改动可提交，继续推送。' -ForegroundColor DarkGray }

& $git branch -M main

# 4. 推送
& $git push -u origin main
if ($LASTEXITCODE -eq 0) {
    Write-Host "已推送：https://github.com/${Owner}/${Repo}" -ForegroundColor Green
    exit 0
}

Write-Host ''
Write-Host '推送失败，按提示对号入座：' -ForegroundColor Yellow
Write-Host '  Repository not found / 找不到仓库'
Write-Host "    先去 https://github.com/new 建 ${Owner}/${Repo}，建的时候别勾 README"
Write-Host '  Permission denied (publickey)'
Write-Host '    公钥没加到当前账号：https://github.com/settings/keys'
Write-Host '  Updates were rejected (non-fast-forward)'
Write-Host '    远端已有提交：git pull --rebase origin main 后再 push'
Write-Host '  Connection closed / timeout'
Write-Host '    代理挡住了 443：把 clash 切全局，或改用 HTTPS：'
Write-Host "    git remote set-url origin https://github.com/${Owner}/${Repo}.git"
exit 1