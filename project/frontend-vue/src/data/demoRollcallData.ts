/** 滚榜播放台的内置演示数据。
 *
 * 形状与 ResolverContestData 完全一致（见 @/types/rollcall）——
 * 后端接口就绪后由 /api/rollcall/... 返回替换，本文件只用于开发与演示。
 *
 * 来源：icpc-resolver-clone 的 _assets/contest-data.json（20 队 / 13 题 /
 * 18 条封榜后提交），已按官方 getNextResolve 语义验证过。
 */
import type { ResolverContestData } from '@/types/rollcall'

export const DEMO_ROLLCALL_DATA: ResolverContestData = {
  "contest": {
    "name": "ICPC World Finals 2026",
    "subtitle": "Baku, Azerbaijan",
    "duration": 300
  },
  "problems": [
    "A",
    "B",
    "C",
    "D",
    "E",
    "F",
    "G",
    "H",
    "I",
    "J",
    "K",
    "L",
    "M"
  ],
  "teams": [
    {
      "id": "MSU",
      "name": "Moscow State University",
      "org": "RUC",
      "label": "ZEROONE",
      "members": [
        "Dmitry Sokolov",
        "Anna Kuznetsova",
        "Ilya Vorobyov (coach)"
      ]
    },
    {
      "id": "THU",
      "name": "Tsinghua University",
      "org": "APAC",
      "label": "THU",
      "members": [
        "Zhang Wei",
        "Li Na",
        "Wang Fang (coach)"
      ]
    },
    {
      "id": "ITMO",
      "name": "St. Petersburg National Research University of IT, Mechanics and Optics",
      "org": "RUC",
      "label": "ITMO",
      "members": [
        "Nikita Orlov",
        "Ekaterina Volkova",
        "Sergey Belov (coach)"
      ]
    },
    {
      "id": "UTOK",
      "name": "The University of Tokyo",
      "org": "APAC",
      "label": "UTOKYO",
      "members": [
        "Haruto Yamada",
        "Sakura Watanabe",
        "Takeshi Mori (coach)"
      ]
    },
    {
      "id": "BERK",
      "name": "University of California at Berkeley",
      "org": "NA",
      "label": "BERK",
      "members": [
        "Jordan Alvarez",
        "Priya Raman",
        "Michael Chen (coach)"
      ]
    },
    {
      "id": "PKU",
      "name": "Peking University",
      "org": "APAC",
      "label": "PKU",
      "members": [
        "Chen Jiahao",
        "Liu Yang",
        "Zhang Min (coach)"
      ]
    },
    {
      "id": "UNZ",
      "name": "University of Zagreb",
      "org": "Europe",
      "label": "UNIZG",
      "members": [
        "Luka Horvat",
        "Maja Kovac",
        "Ivan Petrovic (coach)"
      ]
    },
    {
      "id": "MIT",
      "name": "Massachusetts Institute of Technology",
      "org": "NA",
      "label": "MIT",
      "members": [
        "Alex Rivera",
        "Sam Okafor",
        "Riley Nguyen (coach)"
      ]
    },
    {
      "id": "SJTU",
      "name": "Shanghai Jiao Tong University",
      "org": "APAC",
      "label": "SJTU",
      "members": [
        "Zhang Hao",
        "Wang Lei",
        "Zhao Jing (coach)"
      ]
    },
    {
      "id": "CUNI",
      "name": "Charles University in Prague",
      "org": "Europe",
      "label": "CULPR",
      "members": [
        "Petr Dvorak",
        "Tereza Novak",
        "Jan Horak (coach)"
      ]
    },
    {
      "id": "UW",
      "name": "University of Warsaw",
      "org": "Europe",
      "label": "UW",
      "members": [
        "Jakub Kowalski",
        "Zofia Wisniewska",
        "Piotr Zielinski (coach)"
      ]
    },
    {
      "id": "NUS",
      "name": "National University of Singapore",
      "org": "APAC",
      "label": "NUS",
      "members": [
        "Wei Ling",
        "Tan Ming",
        "Lim Wei Jie (coach)"
      ]
    },
    {
      "id": "KTH",
      "name": "KTH Royal Institute of Technology",
      "org": "Europe",
      "label": "KTH",
      "members": [
        "Erik Lindqvist",
        "Sara Johansson",
        "Anders Nilsson (coach)"
      ]
    },
    {
      "id": "ETH",
      "name": "ETH Zurich",
      "org": "Europe",
      "label": "ETH",
      "members": [
        "Luca Meier",
        "Anna Frei",
        "Thomas Gerber (coach)"
      ]
    },
    {
      "id": "KOREA",
      "name": "Korea University",
      "org": "APAC",
      "label": "KOREA",
      "members": [
        "Kim Minjun",
        "Lee Seoyeon",
        "Park Jihoon (coach)"
      ]
    },
    {
      "id": "UPC",
      "name": "Universitat Politecnica de Catalunya",
      "org": "Europe",
      "label": "UPC",
      "members": [
        "Marc Puig",
        "Laia Bosch",
        "Oriol Camps (coach)"
      ]
    },
    {
      "id": "IITD",
      "name": "Indian Institute of Technology Delhi",
      "org": "APAC",
      "label": "IITD",
      "members": [
        "Arjun Mehta",
        "Priya Sharma",
        "Rohan's Iyer (coach)"
      ]
    },
    {
      "id": "WATERLOO",
      "name": "University of Waterloo",
      "org": "NA",
      "label": "UWAT",
      "members": [
        "Daniel Osei",
        "Grace Liu",
        "Robert Mills (coach)"
      ]
    },
    {
      "id": "ORSTEL",
      "name": "Institut Polytechnique de Toulouse",
      "org": "Europe",
      "label": "IPT",
      "members": [
        "Hugo Laurent",
        "Chloe Martin",
        "Pierre Dubois (coach)"
      ]
    },
    {
      "id": "UCT",
      "name": "University of Cape Town",
      "org": "Africa",
      "label": "UCT",
      "members": [
        "Thabo Nkosi",
        "Aisha Khan",
        "Johan van Wyk (coach)"
      ]
    }
  ],
  "initialOrder": [
    "BERK",
    "UNZ",
    "MIT",
    "UW",
    "NUS",
    "KTH",
    "ITMO",
    "CUNI",
    "ETH",
    "MSU",
    "THU",
    "PKU",
    "SJTU",
    "IITD",
    "UTOK",
    "KOREA",
    "UCT",
    "WATERLOO",
    "UPC",
    "ORSTEL"
  ],
  "results": {
    "MSU": {
      "A": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 16,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 9,
        "fts": true
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 20,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 22,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 33,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 30,
        "fts": false
      },
      "G": null,
      "H": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 44,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 40,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "PENDING",
        "attempts": 2,
        "time": 279,
        "fts": false
      },
      "L": null,
      "M": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 29,
        "fts": true
      }
    },
    "THU": {
      "A": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 46,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 25,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 9,
        "fts": true
      },
      "D": null,
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 42,
        "fts": false
      },
      "F": null,
      "G": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 5,
        "fts": false
      },
      "H": null,
      "I": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 66,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 45,
        "fts": false
      },
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 6,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 43,
        "fts": false
      },
      "M": null
    },
    "ITMO": {
      "A": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 46,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 42,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 47,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 38,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 49,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 57,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 17,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 19,
        "fts": true
      },
      "I": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 114,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 29,
        "fts": false
      },
      "L": null,
      "M": null
    },
    "UTOK": {
      "A": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 50,
        "fts": false
      },
      "B": null,
      "C": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 69,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 11,
        "fts": true
      },
      "E": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 70,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 85,
        "fts": false
      },
      "G": null,
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 70,
        "fts": false
      },
      "I": null,
      "J": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 22,
        "fts": true
      },
      "K": null,
      "L": null,
      "M": null
    },
    "BERK": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 94,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 46,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 71,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 56,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 88,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 89,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 41,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 98,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 101,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 56,
        "fts": false
      },
      "K": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 45,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 90,
        "fts": false
      },
      "M": {
        "status": "FAILED",
        "attempts": 4,
        "time": 166,
        "fts": false
      }
    },
    "PKU": {
      "A": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 4,
        "fts": true
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 88,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 94,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 67,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 143,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 126,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 44,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 113,
        "fts": false
      },
      "I": null,
      "J": null,
      "K": {
        "status": "PENDING",
        "attempts": 4,
        "time": 271,
        "fts": false
      },
      "L": {
        "status": "PENDING",
        "attempts": 3,
        "time": 293,
        "fts": false
      },
      "M": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 61,
        "fts": false
      }
    },
    "UNZ": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 102,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 103,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 107,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 80,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 13,
        "fts": true
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 126,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 70,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 132,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 147,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 94,
        "fts": false
      },
      "K": null,
      "L": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 128,
        "fts": false
      },
      "M": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 80,
        "fts": false
      }
    },
    "MIT": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 132,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 82,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 111,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 104,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 138,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 160,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 97,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 131,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 22,
        "fts": true
      },
      "J": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 101,
        "fts": false
      },
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 73,
        "fts": false
      },
      "L": null,
      "M": null
    },
    "SJTU": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 148,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 142,
        "fts": false
      },
      "C": null,
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 188,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 137,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 17,
        "fts": true
      },
      "G": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 141,
        "fts": false
      },
      "H": null,
      "I": null,
      "J": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 186,
        "fts": false
      },
      "K": {
        "status": "FAILED",
        "attempts": 2,
        "time": 277,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 135,
        "fts": false
      },
      "M": null
    },
    "CUNI": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 172,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 117,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 114,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 123,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 210,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 161,
        "fts": false
      },
      "G": {
        "status": "FAILED",
        "attempts": 3,
        "time": 226,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 162,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 127,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 194,
        "fts": false
      },
      "K": {
        "status": "FAILED",
        "attempts": 2,
        "time": 229,
        "fts": false
      },
      "L": null,
      "M": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 114,
        "fts": false
      }
    },
    "UW": {
      "A": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 167,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 183,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 167,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 166,
        "fts": false
      },
      "E": null,
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 177,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 177,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 163,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 227,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 155,
        "fts": false
      },
      "K": {
        "status": "PENDING",
        "attempts": 3,
        "time": 266,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 28,
        "fts": true
      },
      "M": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 192,
        "fts": false
      }
    },
    "NUS": {
      "A": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 146,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 163,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 159,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 156,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 184,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 201,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 189,
        "fts": false
      },
      "H": {
        "status": "PENDING",
        "attempts": 2,
        "time": 288,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 202,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 197,
        "fts": false
      },
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 122,
        "fts": false
      },
      "L": {
        "status": "PENDING",
        "attempts": 2,
        "time": 286,
        "fts": false
      },
      "M": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 237,
        "fts": false
      }
    },
    "KTH": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 184,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 170,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 224,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 199,
        "fts": false
      },
      "E": {
        "status": "PENDING",
        "attempts": 3,
        "time": 262,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 212,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 171,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 215,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 292,
        "fts": false
      },
      "J": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 276,
        "fts": false
      },
      "K": {
        "status": "PENDING",
        "attempts": 3,
        "time": 276,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 173,
        "fts": false
      },
      "M": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 245,
        "fts": false
      }
    },
    "ETH": {
      "A": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 228,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 194,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 171,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 203,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 223,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 242,
        "fts": false
      },
      "G": {
        "status": "PENDING",
        "attempts": 2,
        "time": 274,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 187,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 215,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 156,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 4,
        "time": 182,
        "fts": false
      },
      "M": null
    },
    "KOREA": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 195,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 182,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 250,
        "fts": false
      },
      "D": null,
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 201,
        "fts": false
      },
      "F": null,
      "G": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 203,
        "fts": false
      },
      "H": null,
      "I": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 219,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 110,
        "fts": false
      },
      "L": {
        "status": "FAILED",
        "attempts": 3,
        "time": 173,
        "fts": false
      },
      "M": null
    },
    "UPC": {
      "A": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 296,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 271,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 236,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 242,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 196,
        "fts": false
      },
      "F": {
        "status": "PENDING",
        "attempts": 3,
        "time": 281,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 202,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 241,
        "fts": false
      },
      "I": null,
      "J": {
        "status": "PENDING",
        "attempts": 2,
        "time": 291,
        "fts": false
      },
      "K": {
        "status": "FAILED",
        "attempts": 3,
        "time": 236,
        "fts": false
      },
      "L": null,
      "M": {
        "status": "FAILED",
        "attempts": 2,
        "time": 170,
        "fts": false
      }
    },
    "IITD": {
      "A": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 244,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 237,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 244,
        "fts": false
      },
      "D": {
        "status": "PENDING",
        "attempts": 3,
        "time": 284,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 296,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 239,
        "fts": false
      },
      "G": {
        "status": "PENDING",
        "attempts": 4,
        "time": 258,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 258,
        "fts": false
      },
      "I": {
        "status": "SOLVED",
        "attempts": 5,
        "time": 296,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 201,
        "fts": false
      },
      "L": {
        "status": "FAILED",
        "attempts": 3,
        "time": 189,
        "fts": false
      },
      "M": null
    },
    "WATERLOO": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 203,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 215,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 263,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 270,
        "fts": false
      },
      "E": {
        "status": "PENDING",
        "attempts": 2,
        "time": 273,
        "fts": false
      },
      "F": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 235,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 244,
        "fts": false
      },
      "H": {
        "status": "PENDING",
        "attempts": 5,
        "time": 268,
        "fts": false
      },
      "I": null,
      "J": null,
      "K": {
        "status": "FAILED",
        "attempts": 3,
        "time": 253,
        "fts": false
      },
      "L": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 191,
        "fts": false
      },
      "M": null
    },
    "ORSTEL": {
      "A": {
        "status": "PENDING",
        "attempts": 4,
        "time": 259,
        "fts": false
      },
      "B": null,
      "C": null,
      "D": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 199,
        "fts": false
      },
      "E": null,
      "F": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 296,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 245,
        "fts": false
      },
      "H": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 291,
        "fts": false
      },
      "I": null,
      "J": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 296,
        "fts": false
      },
      "K": {
        "status": "FAILED",
        "attempts": 4,
        "time": 152,
        "fts": false
      },
      "L": null,
      "M": {
        "status": "FAILED",
        "attempts": 3,
        "time": 195,
        "fts": false
      }
    },
    "UCT": {
      "A": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 296,
        "fts": false
      },
      "B": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 261,
        "fts": false
      },
      "C": {
        "status": "SOLVED",
        "attempts": 2,
        "time": 198,
        "fts": false
      },
      "D": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 291,
        "fts": false
      },
      "E": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 219,
        "fts": false
      },
      "F": {
        "status": "PENDING",
        "attempts": 2,
        "time": 264,
        "fts": false
      },
      "G": {
        "status": "SOLVED",
        "attempts": 1,
        "time": 247,
        "fts": false
      },
      "H": null,
      "I": {
        "status": "PENDING",
        "attempts": 2,
        "time": 276,
        "fts": false
      },
      "J": null,
      "K": {
        "status": "SOLVED",
        "attempts": 3,
        "time": 166,
        "fts": false
      },
      "L": {
        "status": "FAILED",
        "attempts": 3,
        "time": 281,
        "fts": false
      },
      "M": {
        "status": "FAILED",
        "attempts": 4,
        "time": 258,
        "fts": false
      }
    }
  },
  "pending": [
    {
      "team": "PKU",
      "problem": "K",
      "attempts": 4,
      "time": 271,
      "solved": false
    },
    {
      "team": "KTH",
      "problem": "E",
      "attempts": 3,
      "time": 262,
      "solved": false
    },
    {
      "team": "NUS",
      "problem": "H",
      "attempts": 2,
      "time": 288,
      "solved": true
    },
    {
      "team": "UCT",
      "problem": "I",
      "attempts": 2,
      "time": 276,
      "solved": false
    },
    {
      "team": "IITD",
      "problem": "D",
      "attempts": 3,
      "time": 284,
      "solved": true
    },
    {
      "team": "UPC",
      "problem": "J",
      "attempts": 2,
      "time": 291,
      "solved": true
    },
    {
      "team": "WATERLOO",
      "problem": "H",
      "attempts": 5,
      "time": 268,
      "solved": false
    },
    {
      "team": "MSU",
      "problem": "K",
      "attempts": 2,
      "time": 279,
      "solved": false
    },
    {
      "team": "UW",
      "problem": "K",
      "attempts": 3,
      "time": 266,
      "solved": true
    },
    {
      "team": "ETH",
      "problem": "G",
      "attempts": 2,
      "time": 274,
      "solved": false
    },
    {
      "team": "ORSTEL",
      "problem": "A",
      "attempts": 4,
      "time": 259,
      "solved": false
    },
    {
      "team": "NUS",
      "problem": "L",
      "attempts": 2,
      "time": 286,
      "solved": true
    },
    {
      "team": "PKU",
      "problem": "L",
      "attempts": 3,
      "time": 293,
      "solved": true
    },
    {
      "team": "UCT",
      "problem": "F",
      "attempts": 2,
      "time": 264,
      "solved": true
    },
    {
      "team": "IITD",
      "problem": "G",
      "attempts": 4,
      "time": 258,
      "solved": true
    },
    {
      "team": "UPC",
      "problem": "F",
      "attempts": 3,
      "time": 281,
      "solved": true
    },
    {
      "team": "WATERLOO",
      "problem": "E",
      "attempts": 2,
      "time": 273,
      "solved": true
    },
    {
      "team": "KTH",
      "problem": "K",
      "attempts": 3,
      "time": 276,
      "solved": false
    }
  ],
  "firstToSolve": {
    "A": {
      "team": "PKU",
      "time": 4
    },
    "B": {
      "team": "MSU",
      "time": 9
    },
    "C": {
      "team": "THU",
      "time": 9
    },
    "D": {
      "team": "UTOK",
      "time": 11
    },
    "E": {
      "team": "UNZ",
      "time": 13
    },
    "F": {
      "team": "SJTU",
      "time": 17
    },
    "H": {
      "team": "ITMO",
      "time": 19
    },
    "I": {
      "team": "MIT",
      "time": 22
    },
    "J": {
      "team": "UTOK",
      "time": 22
    },
    "L": {
      "team": "UW",
      "time": 28
    },
    "M": {
      "team": "MSU",
      "time": 29
    }
  }
}
