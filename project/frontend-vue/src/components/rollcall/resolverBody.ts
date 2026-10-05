/**
 * Resolver DOM 骨架 —— 从 icpc-resolver-clone 的 template.html <body> 整体抽取。
 *
 * 包含 #stage（画面）与 #hud（控制条）。**HUD 元素必须存在**：内核在挂载时
 * 给 #bFwd/#bBack/#bAuto/#bInfo/#bLegend/#bSpeed/#stStep 绑 onclick 与
 * aria-pressed，缺任一元素都会抛 [resolver] missing node 而整个内核挂不上。
 *
 * 播放台看不到它，是因为 mountResolver 传了 showHud:false → style.display='none'；
 * 控制权在设置页（/rollcall），经 BroadcastChannel 下发命令。
 *
 * 搬运规则：与 resolverKernel.ts 一致，除缩进外不改结构。
 */
export const RESOLVER_BODY_HTML = `<div id="stage">

  <!-- ============================ SCOREBOARD ====================== -->
  <div class="view on" id="board">
    <div id="head">
      <span id="hRank">Rank</span>
      <span id="hName">Name</span>
      <span id="hSolved">Solved</span>
      <span id="hTime">Penalty</span>
      <span id="hSrc"></span>
      <span id="hFts"></span>
    </div>
    <div id="rows"><div id="rowsInner"></div></div>
    <div id="probhead"></div>
    <div id="ifbox"></div>
    <div id="legend">
      <div class="li"><i class="fts"></i><span>First to Solve</span></div>
      <div class="li"><i class="solved"></i><span>Solved Problem</span></div>
      <div class="li"><i class="failed"></i><span>Rejected Submission</span></div>
      <div class="li"><i class="pending"></i><span>Pending Submission</span></div>
      <div class="li"><i class="none">-</i><span>No Submission</span></div>
    </div>
  </div>

  <!-- ============================= SPLASH ========================= -->
  <div class="view" id="splash">
    <div class="wrap">
      <div id="spTitle"></div>
      <div id="spPending"></div>
      <div id="spBanner">ICPC Resolver</div>
      <div id="spCols">
        <div class="col">
          <div id="spTag">Concept by</div>
          <div class="names">Fredrik Niemelä<br>Mattias de Zalenski<br>KTH Royal Institute of Technology</div>
        </div>
        <div class="col right">
          <div id="spTag">Implementation by</div>
          <div class="names">Tim deBoer<br>Red Hat</div>
        </div>
      </div>
    </div>
    <div id="spVer">v2.6.1331</div>
  </div>

  <!-- ============================= AWARD ========================== -->
  <div class="view" id="award">
      <div id="awPhoto"><div id="awMonogram"></div></div>
      <div id="awPanel">
        <div id="awCite"></div>
        <div id="awName"></div>
        <div id="awMeta"><span id="awScore"></span><span id="awRegion"></span></div>
        <div id="awPeople"></div>
      </div>
      <div id="awMedals">
        <i class="g" id="mG"></i><i class="s" id="mS"></i><i class="b" id="mB"></i>
      </div>
    </div>

  <div id="msg"></div>
</div>

<div id="hud">
  <button id="bBegin">&#124;&#9664; Begin</button>
  <button id="bBack">&#9664; Reverse</button>
  <button id="bFwd">Advance &#9654;</button>
  <button id="bAward">Award</button>
  <button id="bAuto">Auto</button>
  <button id="bInfo" aria-pressed="true">What-if box</button>
  <button id="bLegend" aria-pressed="true">Legend</button>
  <button id="bSpeed">Speed 1.0&#215;</button>
  <div class="st" id="stStep"></div>
  <div class="sp"></div>
  <div class="st">
    <kbd>Space</kbd>/<kbd>click</kbd> step &middot; <kbd>R</kbd> reverse &middot;
    <kbd>0</kbd> begin &middot; <kbd>I</kbd> box &middot; <kbd>H</kbd> hud
  </div>
</div>`
