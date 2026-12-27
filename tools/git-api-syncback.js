// API 推送后的回同步：将本地提交按 GitHub Git Data API 归一化规则重建，使本地与远端 sha 完全一致。
// 用法：node tools/git-api-syncback.js <remoteSha> <localShaWithSameTree> [owner/repo] [branch]

const { execFileSync } = require('child_process');

function runCmd(bin, args, opts = {}) {
  return execFileSync(bin, args, { encoding: 'utf8', maxBuffer: 64e6, ...opts }).trim();
}
function git(args, opts = {}) { return runCmd('git', args, opts); }

const remoteSha = process.argv[2];
const localSha = process.argv[3];
const repo = process.argv[4] || '5h1iky/wanshang-yinfu';
const branch = process.argv[5] || 'main';
if (!remoteSha || !localSha) {
  console.error('usage: node git-api-syncback.js <remoteSha> <localShaWithSameTree> [owner/repo] [branch]');
  process.exit(1);
}

(async () => {
  const localRaw = execFileSync('git', ['cat-file', 'commit', localSha], { maxBuffer: 64e6 }).toString('utf8');
  const sep = localRaw.indexOf('\n\n');
  const localHeader = localRaw.slice(0, sep);
  const localMsg = localRaw.slice(sep + 2);
  const localTree = git(['show', '-s', '--format=%T', localSha]);

  const token = runCmd('gh', ['auth', 'token']);
  const res = await fetch(`https://api.github.com/repos/${repo}/git/commits/${remoteSha}`, {
    headers: { Authorization: 'Bearer ' + token, Accept: 'application/vnd.github+json', 'User-Agent': 'syncback' },
  });
  if (!res.ok) throw new Error('HTTP ' + res.status + ' ' + (await res.text()).slice(0, 200));
  const j = await res.json();
  if (j.tree.sha !== localTree) throw new Error(`树不一致：本地 ${localTree} vs 远端 ${j.tree.sha}`);

  const rebuiltBody = localHeader + '\n\n' + localMsg.replace(/\n$/, '');
  const rebuilt = git(['hash-object', '-t', 'commit', '-w', '--stdin'], { input: rebuiltBody });

  console.log('重建 sha: ' + rebuilt);
  console.log('远端 sha: ' + remoteSha);
  if (rebuilt !== remoteSha) {
    console.error('重建结果与远端不一致');
    process.exit(1);
  }

  git(['update-ref', `refs/heads/${branch}`, remoteSha]);
  git(['update-ref', `refs/remotes/origin/${branch}`, remoteSha]);
  console.log('✅ 已对齐：' + branch + ' 与 origin/' + branch + ' 均指向 ' + remoteSha.slice(0, 12));
})();
