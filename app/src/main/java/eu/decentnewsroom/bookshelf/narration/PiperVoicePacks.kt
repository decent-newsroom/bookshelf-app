package eu.decentnewsroom.bookshelf.narration

// Single-speaker, medium-quality INT8 archives. Each carries its own model card and pronunciation data.
// For a new voice, check the embedded ONNX metadata, upstream terms and both hashes before listing it.
private fun piperPack(
    locale: String,
    speaker: String,
    name: String,
    language: String,
    downloadBytes: Long,
    installedBytes: Long,
    sha256: String,
    contentSha256: String,
    cardDirectory: String = speaker,
): VoicePack {
    val model = "$locale-$speaker-medium"
    val card = "${locale.substringBefore('_')}/$locale/$cardDirectory/medium/MODEL_CARD"
    return VoicePack(
        id = "vits-piper-$model-int8",
        name = "Piper · $name",
        languages = language,
        license = "Voice details & terms",
        licenseUrl = "https://huggingface.co/rhasspy/piper-voices/blob/main/$card",
        voices = listOf(NarrationVoice(name, locale.replace('_', '-'))),
        downloadBytes = downloadBytes,
        installedBytes = installedBytes,
        sha256 = sha256,
        contentSha256 = contentSha256,
        requiredFiles = setOf("$model.onnx", "tokens.txt", "$ESPEAK/phondata", "MODEL_CARD"),
        piper = PiperModel("$model.onnx", sampleRate = 22_050, speakerCount = 1),
    )
}

internal val piperVoicePacks = listOf(
    piperPack(
        "ar_JO", "kareem", "Kareem", "Arabic (Jordan)",
        20_968_771, 36_577_623,
        "215910431bbe8236b77242b19d869a4eda6073e9cd424bec45b6d4a59a790d82",
        "6fbe68d866ab578931ac9aec6f78b395a97dc3465cc4c745654b6c2e51c87530",
    ),
    piperPack(
        "cs_CZ", "jirka", "Jirka", "Czech (Czech Republic)",
        21_002_417, 36_577_622,
        "45377b35ce823eaac5d76a5530b48fb5ad386a4e07db6ff36aa7c417d6bd0a6d",
        "5c5a377bdc7a1982248223ea0dc10d8f2a492c4c0daa4eb2bb62305525d2b78e",
    ),
    piperPack(
        "da_DK", "talesyntese", "Talesyntese", "Danish (Denmark)",
        21_025_554, 36_577_473,
        "83c5b433e97c86109d659d7adcfc865bdf5bc570baa1e1ce8357f4fbf7346a7e",
        "829028e5332a46e8396d0eaec0620d49e0275141e0fddbed3211a4a13ce7010f",
    ),
    piperPack(
        "de_DE", "thorsten", "Thorsten", "German (Germany)",
        20_949_833, 36_577_367,
        "07e240b7b9c1fc9211d5a69512f8cbe11b3286c2ed79c15c076ac6ed427fdf13",
        "9cdfc0b581a68a687772bf1327e5fb1c4ad536eaa96ee7d451c6a8806cb9b9cb",
    ),
    piperPack(
        "en_US", "lessac", "Lessac", "English (United States)",
        20_969_179, 36_577_521,
        "f1c6d0295cf16087b05f80fdca5b44daca5cd78e2c425d419a42ba34929805f9",
        "2d2168c53efd257ada3f38fd9b440d346f832e507e964c6897696c566b8563cf",
    ),
    piperPack(
        "en_GB", "alan", "Alan", "English (United Kingdom)",
        21_103_831, 36_679_532,
        "f0b2526c9600657141ccbbe412f6159dceedab5bab4ba4e8857d9443acb50de4",
        "3ff4535b5fc2de8eeda456b783f305bea3ce002e031e5bdb4847e664e2627aa1",
    ),
    piperPack(
        "es_ES", "davefx", "DaveFX", "Spanish (Spain)",
        21_171_632, 36_577_368,
        "8bb8ac1cefb727caec9bd9c6c3185c673c8b42c53bd29bb25d5a7715dac37125",
        "3afc552613d2ad218722424a8e0bc84d528d10814f22e7bff4056f078cb6ae6e",
    ),
    piperPack(
        "fi_FI", "harri", "Harri", "Finnish (Finland)",
        20_984_753, 36_577_463,
        "b69b4c4465787dd4b9778d16b812ed7577a4051551cd87b88e0762309499c3c5",
        "0f5a0966a5dbcae2b366675f9bba52a7271bcd8d91a8a282d47a1edd8c78dea0",
    ),
    piperPack(
        "fr_FR", "siwis", "Siwis", "French (France)",
        20_914_888, 36_577_449,
        "3909cff9b3cfd4820c66aa13bf554315c82e34899c161f0b446ece372bc4b5ec",
        "ef2b87d6a50096a240d23b00750763eec2bc1b56f8c87ba62aa47647d15f081a",
    ),
    piperPack(
        "hi_IN", "rohan", "Rohan", "Hindi (India)",
        21_064_499, 36_299_743,
        "b306822fe16516d3c882e070a7205d781524bd9e8f2d121c3da3e504afe20e05",
        "7f0b338952b30e84eed8c95bb7ec2307a1f4c6cd6a9c8fd189c46404926d2922",
    ),
    piperPack(
        "hu_HU", "anna", "Anna", "Hungarian (Hungary)",
        21_113_090, 36_577_617,
        "23f9e9fd59ae28fe04796c84079ed1bcf474e1bd35b97c55447fcc3c4e5e42e1",
        "7027eb0956b67455e1b5f18b3b88fad24ebf586633c917766540e4bd0dfe5eea",
    ),
    piperPack(
        "it_IT", "paola", "Paola", "Italian (Italy)",
        21_143_212, 36_584_266,
        "2b975ed305391c056944a4dde67ee754dd824099503a860295bb4c1d724662d8",
        "32aee51a4994379eb9125f4e66093f3ee541eea577d14db4002b14679e629a56",
    ),
    piperPack(
        "nl_NL", "ronnie", "Ronnie", "Dutch (Netherlands)",
        21_158_108, 36_341_789,
        "eb16022c9c8ee48b75dc833e8a8b04e08730929ea68cde9b67e2dc712f988978",
        "17567e8e68d98d3396895e54c76fec9f748bb3ea99c0a782f18435e062ed51d8",
    ),
    piperPack(
        "pl_PL", "gosia", "Gosia", "Polish (Poland)",
        21_109_262, 36_679_415,
        "72acac4c4b031725c41a61b3af0314a3d30e1ec2cd83ee410ea5f9e6d2d9d4fb",
        "e34f85c335be047b112ccc2f02bd425646715860de5787966e84bebacc7609d7",
    ),
    piperPack(
        "pt_BR", "faber", "Faber", "Portuguese (Brazil)",
        21_336_772, 36_679_473,
        "dbc8b1d7d729fd417ea78a350ed35696c928770ac93513d3f507bd4e88eee3fd",
        "ff2448bc038be681e21a03402fbcf96bc9875754ebffd0771365738f8aa39441",
    ),
    piperPack(
        "pt_PT", "tugao", "Tugão", "Portuguese (Portugal)",
        21_253_211, 36_679_687,
        "8f4c5e4a5994d0d1a2c10fb3035631add0460ea5c776f5ea40d3d6051140dbc3",
        "34fadea63b64a023e94f9eb0cc4920ebf419d47800c3ff11d84ffcdfab94539b",
        cardDirectory = "tug%C3%A3o",
    ),
    piperPack(
        "ru_RU", "denis", "Denis", "Russian (Russia)",
        21_058_905, 36_577_372,
        "d710e29eb7854c42461d16d65d3cef753cc559639ca75806edc75ba71f23af66",
        "2292057399021cbe8254e68e941af8b1aba98616a7657c535eae754612eada01",
    ),
    piperPack(
        "sv_SE", "alma", "Alma", "Swedish (Sweden)",
        21_017_826, 37_324_554,
        "a1d0b72ffba2f49a5b02396ebf818cbccc7bb23a16d9978ff37dfb9a6321deaa",
        "b3e87ba4135a3be9fa6e4536b51c0dd44dc97a6f2aacc88ddffa6db5908c26a7",
    ),
)
