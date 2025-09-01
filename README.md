# SciSketch Server

This repository contains the backend server for SciSketch.

## Clone the Repository

```bash
git clone https://gitlab.com/sciketch/scisketch-server.git
cd scisketch-server
```

## Set Up a Virtual Environment

Create a virtual environment named `venv`:

```bash
python -m venv venv
```

### Activate the Virtual Environment

- **Windows:**
    ```bash
    venv\Scripts\activate.bat
    ```
- **macOS/Linux:**
    ```bash
    source venv/bin/activate
    ```

## Install Django

With the virtual environment activated, install Django:

```bash
python -m pip install Django
```

## Run the Development Server

To verify everything is set up correctly, start the development server:

```bash
python manage.py runserver
```

You're now ready to start developing!