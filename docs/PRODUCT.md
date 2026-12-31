# Enough: research and product design

30 December 2026. "Enough" is a working name.

**In one line:** Android can tell you that you used Instagram for an hour. Enough stops you after ten
minutes in one go, gives you a break, and does not let you talk yourself out of it.

## 1. What keeps people hooked

| Cause | Evidence | Strength |
|---|---|---|
| **Habit, not notifications.** People pick the phone up by themselves. | 89% of phone interactions were started by the user, in over 200 hours of video ([Heitmayer & Lahlou 2021](https://researchonline.lse.ac.uk/id/eprint/107820)) | Good |
| **Self-control loses in the moment.** People use more than they want to, and use today raises use tomorrow. | Randomised trial, about 2,000 people: self-control problems cause 31% of social media use ([Allcott, Gentzkow & Song 2022](https://www.nber.org/papers/w28936)) | Strong |
| **No stopping point.** Infinite scroll and autoplay remove the moment where you would stop. | User survey ([WIK 2025](https://www.wik.org/fileadmin/user_upload/Unternehmen/Veroeffentlichungen/Working_Papers/2025/WIK-Working_paper_No13.pdf)); replacing autoplay raised the feeling of control in a small 2026 study | Medium. [Critics](https://itif.org/publications/2026/12/14/fact-checking-claims-of-addictive-design/) say the evidence is limited |
| **Unpredictable rewards.** The next post might be great, as with a slot machine. | Mostly theory for feeds. In games, 85% of top-grossing titles examined used it ([DiGRA](https://dl.digra.org/index.php/dl/article/download/2764/2748/2808)) | Medium |
| **Fear of losing something.** Daily rewards, streaks, near misses. | Player surveys and [reviews](https://real.mtak.hu/243444/1/2006-article-p582.pdf) | Medium, mostly correlation |
| **Drifting.** You come to answer a message and end up scrolling. | Recommended feeds were the most regretted, 17 people ([arXiv 2410.11354](https://arxiv.org/html/2410.11354v2)) | Weak, small study |

## 2. What helps people cut down

| Finding | What Enough does |
|---|---|
| A pause before opening cut openings of target apps by 57% over six weeks ([PNAS 2023](https://pmc.ncbi.nlm.nih.gov/articles/PMC9974409), co-written by the maker of that app). The *option to back out* had the strongest effect, more than the delay. | The pause has a large "Not now" button that works at once. "Open" has to wait. |
| People get used to a fixed wait ([CHI 2024](https://www.medien.ifi.lmu.de/pubdb/publications/pub/haliburton2024chi/haliburton2024chi.pdf), 1,039 users, 13 weeks on average). | The pause grows by 2 seconds per open after the fifth, up to 20. |
| Optional time limits cut use by 22 minutes a day (17%) in the 2,000-person trial. | Daily limit for each group, with a separate weekend limit. |
| Hard lockouts alone are weaker and get dropped: accepted 36% of the time, against 62% for gentle friction ([CHI 2024](https://arxiv.org/html/2401.16668v2), 42 students). | A 1-minute warning, short breaks instead of all-day bans, and one 5-minute extension a day by default. |
| Use moves elsewhere: to other apps (same study), or to the browser version. | A group has **one shared budget** for apps *and* websites. |
| Over a quarter of users paused their tool, most often starting on a Friday, and in the heat of the moment. The benefit stops while it is off. | Weekend limits, and **making a rule easier waits until tomorrow**. Making it stricter is instant. |
| Most people never change the defaults (90% used the default wait). | Working defaults, and limits suggested from last week's real use, about 25% lower. |
| The biggest change comes in the first three weeks. | After 5 or more comfortable days, Enough offers a limit about 10% lower. |
| If-then plans reduced phone use in some [trials](https://mhealth.jmir.org/2021/11/e26397/PDF). *Replacing* the habit has not been well tested by itself. | You choose what to do instead, and see it at the moment of blocking. |

**A caution.** Blocking all mobile internet for two weeks improved attention and mood, but only about 25% of
people kept to it ([PNAS Nexus 2025](https://academic.oup.com/pnasnexus/article/4/2/pgaf017/8016017)). A
limit people keep beats a stricter one they remove.

## 3. What Android already does, and what we add

| Need | Built into Android | Enough |
|---|---|---|
| Daily limit | Yes, per app. To get around it, you delete the timer. | Shared by a group, and holds until tomorrow |
| **Block after N minutes in one go** | Not found | **Yes, the main feature** |
| **One limit for an app and its website** | Not found. Site timers are separate and described for Chrome only | **Yes, in 9 browsers** |
| **Protection from changing it in the moment** | An optional PIN, which you know yourself | **Yes, with three levels** |
| Pause before opening | Yes on newer phones: Pause Point, Android 17, 10 seconds | Similar. It also shows opens and time left. Can be turned off |
| Suggests a lower limit over time | Not found | Yes |
| Compares with your use before | Charts only | Yes |
| Grey screen at night, silencing notifications | Yes: Bedtime mode and Focus mode | **Not rebuilt.** Enough links to them |

"Not found" means it was absent from Google's help page and the coverage we could read, not that it has been
ruled out. Google is reportedly working on timers for several apps at once. Pause Point shows that Google
will keep copying simple features, so a pause alone is not a product. The lasting value is the
straight-use break, the shared budget, and limits that hold.

### Features taken from other blockers (version 0.2)

| Feature | Seen in | Decision |
|---|---|---|
| Block only Reels or Shorts | ScrollGuard, NoScroll, Stay Focused | **Built.** Works as a member of a group, so every rule applies |
| Block now, for a set time | BlockSite Focus Mode, AppBlock Quick Block | **Built**: 15, 25, 50 or 90 minutes |
| Always blocked | BlockSite, AppBlock | **Built** |
| Insights | BlockSite | **Built**, with findings in words and an AI report |
| Block by keyword | BlockSite, Stay Focused | Later |
| Password, uninstall lock | BlockSite (paid) | No. Waiting until tomorrow does this with less friction |
| Redirect to another site | BlockSite (paid) | No. "Do this instead" covers it |
| Location rules | AppBlock | No. Needs location access |

**Other apps:** Opal is about $100 a year and reviewers call its Android version less complete. one sec is mainly a pause.
AppBlock is strict, at about $30 a year. ScreenZen is free. Prices come from comparison blogs that disagree.

## 4. The rules

1. **Straight use.** After N minutes in a group, it is blocked for M minutes. Short trips out do not reset the timer. Staying away for M minutes does.
2. **Daily limit**, weekday and weekend. The day starts at 04:00, so midnight brings no fresh budget.
3. **Pause** before each new visit. Coming back within a minute is the same visit.
4. **Quiet hours** by day of the week.
5. **Always blocked**, or **block now** for a session. A session can end early after 30 seconds, unless a group is Strict.
6. **Needed:** apps on a group's easy list (LinkedIn at first) can be opened for 5, 15 or 30 minutes while blocked. Only that app opens, the time is counted separately, and the block returns after it. Not in always-blocked groups. Adding to the list on Firm or Strict waits until 04:00.
7. **How firm:** *Gentle* always allows 5 more minutes after a 30-second wait. *Firm* allows it once a day. *Strict* never does. On Firm and Strict, loosening waits until 04:00. New groups can be corrected freely for one hour.

**Left out on purpose:** streaks, points and shaming, which are the tricks we are helping people leave.
Accounts, ads and servers are out too. The phone app has Android's internet permission since 0.4, because Android asks for it even on a home network. It is used only to answer the user's own linked PC, encrypted. The AI report leaves only when the user shares it, after seeing all of it.

## 5. Is it working?

- Main measure: minutes per day in limited apps against the week before, at week 3 and week 8.
- Is it kept: still switched on after 30 days.
- Warning signs: extensions used daily, or groups deleted. Both mean the limits are too tight.

## 6. Known limits

- You can always switch off accessibility access in Android settings. Enough does not fight that. It shows a clear warning.
- Floating video (picture-in-picture) and pages opened *inside* other apps are not counted.
- Address-bar reading was tested in Chrome only. The other 8 browsers still need checking.
- Reels and Shorts are found by view ids that Instagram and YouTube can change in any update. In-app detection is not yet tested on the real apps. Facebook Reels works on the website only.
- Android's Advanced Protection mode on Android 17 reportedly blocks this kind of access.
- Google Play needs target API 36 (this build targets 34), an accessibility declaration and a video of the consent screen. That is release work.

## 7. Next

1. Use it for a week on a real phone and adjust the defaults.
2. Check Samsung Internet, Firefox, Edge and Brave.
3. Confirm Reels and Shorts detection on a real phone. Keyword blocking.
4. Home-screen widget, Hebrew, then Play Store release.
5. iPhone, which needs a separate design around Apple's Screen Time tools.

## Reading notes

Read in full or in large part: the CHI 2024 long-term study and Google's help pages. InteractOut was read partly
through a summary. The other studies were read as abstracts or search summaries, so check the papers before
quoting numbers publicly.

## Do not interrupt listening (0.3, both apps)

Asked for by the user: a long video playing while doing the dishes must not be covered, and skipping a part must not
trigger a block. The problem Enough solves is choosing and scrolling, not finishing what was chosen.

- While something plays in a group, the daily limit, the break, quiet hours and the pause all wait.
- It must start while the group is allowed, so playing something cannot open a block.
- A silence of up to 5 minutes, a skip or a jump is still the same listening. Coming back while it still plays too.
- Once past a limit, going back to browse, or picking another video on a website, brings the block.
- Never on social sites and apps (their clips have sound too), Shorts and Reels, always-blocked groups or a focus session. Time still counts toward the day.
- Can be switched off per group. Switching it on counts as making a rule easier.

Known limits: the view ids of the YouTube app's video page (`Catalog.watchViews`) and Shorts are not confirmed on a current
version. If the video page is not recognised, Enough does not interrupt, so browsing past a limit in that app is not
caught while something plays. In a browser only the sound of the whole browser is known, not of one tab.
