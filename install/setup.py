from setuptools import setup, find_packages

setup(
    name="vera-assistant",
    version="1.0.0",
    author="Vladimír Taraba",
    author_email="vladky@gmail.com",
    description="A health-oriented personal assistant named Vera",
    long_description=open("README.md").read(),
    long_description_content_type="text/markdown",
    url="https://github.com/yourusername/vera-assistant",
    packages=find_packages(),
    classifiers=[
        "Development Status :: 3 - Alpha",
        "Intended Audience :: End Users/Desktop",
        "Operating System :: OS Independent",
        "Programming Language :: Python :: 3",
        "Programming Language :: Python :: 3.7",
        "Programming Language :: Python :: 3.8",
        "Programming Language :: Python :: 3.9",
        "Programming Language :: Python :: 3.10",
        "Programming Language :: Python :: 3.11",
    ],
    install_requires=[
        "openai",
        "speechrecognition",
        "requests",
        "gtts",
        "pyaudio"
    ],
    python_requires=">=3.7",
)
